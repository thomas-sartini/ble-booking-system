"""Compile and run the host tests (no board needed).

Usage: python run_host_tests.py

The compiler command is taken from the environment variable CXX (default: c++), the C
compiler for mbedTLS from CC (default: derived from CXX, e.g. c++ -> cc). Without an
installed compiler, `pip install ziglang` and CXX="python -m ziglang c++" work too.

The secure channel tests need the mbedTLS 2.28 sources, the version of the Arduino core for
the ESP32. Set MBEDTLS_SRC to the unpacked folder of
https://github.com/Mbed-TLS/mbedtls/archive/refs/tags/v2.28.7.tar.gz (the folder that
contains `library` and `include`).

The vectors file still describes the retired v1 handshake as well; only the parts that v4
uses (keys, ticket, update, proof, receipts, negative cases) are turned into vectors.h.
"""

import json
import os
import shlex
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent / "src"
VECTORS = HERE.parents[3] / "tools" / "ble-ref" / "ble-test-vectors.json"
# The modules without hardware access. The others (BLE, NVS, LittleFS, DS3231, GPIO) only
# build for the board.
HOST_SOURCES = ["ble/ble_uuid.cpp",
                "crypto/b64u.cpp", "crypto/p256.cpp",
                "setup/provisioning_bundle.cpp",
                "session/ble_session.cpp", "session/json_records.cpp",
                "session/tls_certificate.cpp", "session/tls_server.cpp",
                "protocol/authorization.cpp", "protocol/jws.cpp",
                "protocol/request_handler.cpp", "protocol/terminal_update.cpp",
                "access/ledger.cpp",
                "device/clock_policy.cpp"]
# The library files that mbedtls_host_config.h needs.
MBEDTLS_MODULES = ["aes", "asn1parse", "asn1write", "bignum", "cipher", "cipher_wrap",
                   "constant_time", "ecdh", "ecdsa", "ecp", "ecp_curves", "gcm", "hmac_drbg",
                   "md", "oid", "pk", "pk_wrap", "pkparse", "pkwrite", "platform",
                   "platform_util", "sha256", "sha512", "ssl_ciphersuites", "ssl_cli", "ssl_msg",
                   "ssl_srv", "ssl_tls", "x509", "x509_create", "x509_crt", "x509write_crt"]


def c_list(items):
    return "{" + ", ".join(json.dumps(i) for i in items) + "}"


def c_str(value) -> str:
    return json.dumps(str(value))


def vectors_header() -> str:
    data = json.loads(VECTORS.read_text(encoding="utf-8"))
    bad_b64u = [n for n in data["negative"] if n["kind"] == "b64u"]
    bad_keys = [n for n in data["negative"] if n["kind"] == "public_key"]
    bad_signatures = [(n["id"], n["hs"], n["sig"], "terminal") for n in data["negative"]
                      if n["kind"] == "handshake"]
    bad_signatures += [(n["id"], n["proof_string"], n["sig"], "device") for n in data["negative"]
                       if n["kind"] == "proof"]
    keys = data["keys"]
    hs = data["handshake"]
    frames = data["frames"]
    receipt = data["receipt"]

    signed = [
        (c_str(hs["hs"]), c_str(hs["hs_sig_b64u"]), "terminal"),
        (c_str(data["proof"]["string"]), c_str(data["proof"]["sig_b64u"]), "device"),
        (c_str(receipt["string"]), c_str(receipt["json"]["sig"]), "terminal"),
        # Same receipt with s replaced by n - s: MUST be accepted (section 3.3).
        (c_str(receipt["string"]), c_str(receipt["high_s_variant"]["json"]["sig"]), "terminal"),
    ]
    lines = [
        "#pragma once",
        "#include <stddef.h>",
        "#include <stdint.h>",
        "#include <vector>",
        "struct KeyVector { const char* name; const char* b64u; const char* hex; const char* privateHex; };",
        "struct BadB64uVector { const char* id; const char* input; };",
        "struct SignedVector { const char* message; const char* signature; const char* key; };",
        "struct BadSignatureVector { const char* id; const char* message; const char* signature; const char* key; };",
        "static const std::vector<KeyVector> kKeyVectors = {",
        *[f"  {{{json.dumps(name)}, {json.dumps(k['public_b64u'])}, {json.dumps(k['public_hex'])}, "
          f"{json.dumps(k.get('private_scalar_hex', ''))}}},"
          for name, k in keys.items()],
        "};",
        "static const std::vector<BadB64uVector> kBadB64uVectors = {",
        *[f"  {{{json.dumps(n['id'])}, {json.dumps(n['input'])}}}," for n in bad_b64u],
        "};",
        "static const std::vector<BadB64uVector> kBadPublicKeyVectors = {",
        *[f"  {{{json.dumps(n['id'])}, {json.dumps(n['public_b64u'])}}}," for n in bad_keys],
        "};",
        f"static const int64_t kVectorTid = {data['scenario']['tid']};",
        f"static const int64_t kVectorRid = {data['scenario']['rid']};",
        # The AUTH_REQ of the vector CHECK_IN and the RESULT the terminal answers.
        f"static const char* const kCheckInAuthReq = {c_str(frames['app_to_terminal']['messages'][1]['plaintext'])};",
        f"static const char* const kCheckInResult = {c_str(frames['terminal_to_app']['messages'][2]['plaintext'])};",
        "static const std::vector<SignedVector> kSignedVectors = {",
        *[f"  {{{m}, {s}, {json.dumps(k)}}}," for m, s, k in signed],
        "};",
        "struct JwsVector { const char* id; const char* jws; const char* expect; };",
        "struct TimeVector { int64_t now; const char* expect; };",
        f"static const char* const kBackendKid = {c_str(keys['backend']['kid'])};",
        f"static const char* const kTicketJws = {c_str(data['ticket']['jws'])};",
        f"static const int64_t kTicketNbf = {data['ticket']['claims']['nbf']};",
        f"static const int64_t kTicketExp = {data['ticket']['claims']['exp']};",
        f"static const char* const kUpdateJws = {c_str(data['update']['jws'])};",
        f"static const int64_t kUpdateIat = {data['update']['claims']['iat']};",
        f"static const int64_t kUpdateAck = {data['update']['claims']['ack']};",
        "static const std::vector<JwsVector> kBadTicketJws = {",
        *[f"  {{{c_str(n['id'])}, {c_str(n['jws'])}, {c_str(n['expect'])}}},"
          for n in data["negative"] if n["kind"] == "ticket" and n["id"].startswith("jws_")],
        "};",
        "static const std::vector<JwsVector> kBadUpdateJws = {",
        *[f"  {{{c_str(n['id'])}, {c_str(n['jws'])}, {c_str(n['expect'])}}},"
          for n in data["negative"] if n["kind"] == "update"],
        "};",
        "static const std::vector<TimeVector> kTicketTimeChecks = {",
        *[f"  {{{t['now']}, {c_str(t['expect'])}}}," for t in data["ticket"]["time_checks"]],
        "};",
        f"static const char* const kReceiptJson = {c_str(json.dumps(data['receipt']['json'], separators=(',', ':')))};",
        f"static const char* const kAutoEndString = {c_str(data['receipt']['variants'][1]['string'])};",
        f"static const int64_t kBookingId = {data['scenario']['bid']};",
        f"static const int64_t kBookingEnd = {data['scenario']['booking_end']};",
        f"static const int64_t kCheckInTime = {data['scenario']['checkin_time']};",
        f"static const char* const kTicketJti = {c_str(data['ticket']['claims']['jti'])};",
        "struct TicketVector { const char* id; const char* jws; int64_t now; const char* expect; };",
        f"static const int64_t kTicketNow = {data['ticket']['now']};",
        f"static const char* const kChallengeB64u = {c_str(data['proof']['challenge_b64u'])};",
        f"static const char* const kCheckOutOp = {c_str(data['receipt']['variants'][0]['json']['op'])};",
        f"static const int64_t kCheckOutTime = {data['scenario']['checkout_time']};",
        f"static const char* const kCheckOutReceiptJson = {c_str(json.dumps(data['receipt']['variants'][0]['json'], separators=(',', ':')))};",
        f"static const char* const kCheckOutChallengeB64u = {c_str(data['proof']['variants'][0]['challenge_b64u'])};",
        f"static const char* const kCheckOutProofSig = {c_str(data['proof']['variants'][0]['sig_b64u'])};",
        "static const std::vector<TicketVector> kBadTickets = {",
        *[f"  {{{c_str(n['id'])}, {c_str(n['jws'])}, {n.get('now', data['ticket']['now'])}, "
          f"{c_str(n['expect'])}}},"
          for n in data["negative"] if n["kind"] == "ticket"],
        "};",
        "static const std::vector<BadSignatureVector> kBadSignatureVectors = {",
        *[f"  {{{c_str(i)}, {c_str(m)}, {c_str(s)}, {json.dumps(k)}}},"
          for i, m, s, k in bad_signatures],
        "};",
    ]
    return "\n".join(lines) + "\n"


def find_arduinojson() -> Path:
    """The header-only ArduinoJson library, as installed by the Arduino IDE or arduino-cli."""
    if os.environ.get("ARDUINOJSON_SRC"):
        candidates = [Path(os.environ["ARDUINOJSON_SRC"])]
    else:
        home = Path.home()
        sketchbooks = [home / "Documents" / "Arduino", home / "Arduino",
                       *home.glob("OneDrive*/*/Arduino")]
        candidates = [s / "libraries" / "ArduinoJson" / "src" for s in sketchbooks]
    for candidate in candidates:
        if (candidate / "ArduinoJson.h").is_file():
            return candidate
    sys.exit("ArduinoJson not found. Install it (Library Manager or `arduino-cli lib install "
             "ArduinoJson`) or set ARDUINOJSON_SRC to its src folder.")


def find_mbedtls() -> Path:
    source = Path(os.environ.get("MBEDTLS_SRC", ""))
    if os.environ.get("MBEDTLS_SRC") and (source / "include" / "mbedtls" / "gcm.h").is_file():
        return source
    sys.exit("mbedTLS sources not found. Download "
             "https://github.com/Mbed-TLS/mbedtls/archive/refs/tags/v2.28.7.tar.gz, unpack it "
             "and set MBEDTLS_SRC to the folder that contains `library` and `include`.")


def split_command(text: str) -> list[str]:
    return [p.strip('"') for p in shlex.split(text, posix=os.name != "nt")]


def c_compiler(cxx: list[str]) -> list[str]:
    if os.environ.get("CC"):
        return split_command(os.environ["CC"])
    names = {"c++": "cc", "g++": "gcc", "clang++": "clang"}
    last = cxx[-1]
    return [*cxx[:-1], names.get(last, last.removesuffix("++"))]


def main() -> int:
    compiler = split_command(os.environ.get("CXX", "c++"))
    arduinojson = find_arduinojson()
    mbedtls = find_mbedtls()
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        (tmp_path / "vectors.h").write_text(vectors_header(), encoding="utf-8")
        mbedtls_flags = ["-isystem", str(mbedtls / "include"), f"-I{HERE}",
                         "-DMBEDTLS_CONFIG_FILE=<mbedtls_host_config.h>"]

        # The mbedTLS modules of mbedtls_host_config.h, once, as objects.
        cc = c_compiler(compiler)

        def compile_module(name: str) -> str:
            obj = tmp_path / f"mbedtls_{name}.o"
            subprocess.run([*cc, "-c", "-O1", "-w", *mbedtls_flags,
                            str(mbedtls / "library" / f"{name}.c"), "-o", str(obj)], check=True)
            return str(obj)

        with ThreadPoolExecutor() as pool:
            mbedtls_objects = list(pool.map(compile_module, MBEDTLS_MODULES))

        sources = [HERE / "host_tests.cpp", *(SOURCE / name for name in HOST_SOURCES)]
        # gnu++11 is the language version of the Arduino board package. The libraries are
        # system includes, so that their own warnings do not fail the build.
        flags = ["-std=gnu++11", "-Wall", "-Wextra", "-Werror", "-g", f"-I{tmp}",
                 "-isystem", str(arduinojson), *mbedtls_flags]
        program = tmp_path / ("host_tests" + (".exe" if os.name == "nt" else ""))
        subprocess.run([*compiler, *flags, *map(str, sources), *mbedtls_objects,
                        "-o", str(program)], check=True)
        return subprocess.run([str(program)]).returncode


if __name__ == "__main__":
    sys.exit(main())
