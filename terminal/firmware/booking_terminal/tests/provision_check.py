"""Check setup mode and USB provisioning on a real terminal.

The terminal must have booted in setup mode (jumper from D4 to GND). The check erases the
terminal first and leaves it provisioned for the test scenario of
tools/ble-ref/ble-test-vectors.json: terminal 7, resource 3, the TEST-ONLY backend key
"tk-test" and the label "Box 01". Never use this on a terminal that guards anything.

Setup:  pip install pyserial cryptography
Usage:  python provision_check.py COM7              (setup mode, erases and provisions)
        python provision_check.py COM7 --after-restart
                                                    (after a power cycle: state kept?)
        python provision_check.py COM7 --normal-mode
                                                    (jumper removed: commands refused?)
"""

import argparse
import base64
import json
import sys
import time
from pathlib import Path

import serial
from cryptography.hazmat.primitives.asymmetric import ec

VECTORS = Path(__file__).resolve().parents[4] / "tools" / "ble-ref" / "ble-test-vectors.json"
ANSWER_TIMEOUT = 5.0
# keygen with a fresh key and provision (DS3231, NVS) take longer than the other commands.
SLOW_TIMEOUT = 15.0

results: list[tuple[str, bool, str]] = []


def report(name: str, ok: bool, detail: str = "") -> None:
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name}{': ' + detail if detail else ''}")


class Terminal:
    def __init__(self, port: str):
        self.serial = serial.Serial(port, 115200, timeout=0.2)
        time.sleep(0.5)
        self.serial.reset_input_buffer()

    def send_raw(self, line: bytes, timeout: float = ANSWER_TIMEOUT) -> dict | None:
        """Sends one line and returns the next JSON answer. Log lines are skipped."""
        self.serial.write(line + b"\n")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            text = self.serial.readline().decode("utf-8", errors="replace").strip()
            if text.startswith("{"):
                return json.loads(text)
        return None

    def send(self, command: dict, timeout: float = ANSWER_TIMEOUT) -> dict | None:
        return self.send_raw(json.dumps(command).encode(), timeout)


def b64u_decode(text: str) -> bytes:
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def expect_error(terminal: Terminal, name: str, command, code: str) -> None:
    answer = terminal.send_raw(command) if isinstance(command, bytes) else terminal.send(command)
    report(name, answer == {"ok": False, "error": code}, str(answer))


def bundle(vectors: dict, tid: int = 7, rid: int = 3, keys=None) -> dict:
    backend = vectors["keys"]["backend"]
    return {
        "terminalId": tid,
        "resourceId": rid,
        "backendKeys": keys or [{"kid": backend["kid"], "publicKey": backend["public_b64u"]}],
        "time": int(time.time()),
    }


def check_setup_mode(terminal: Terminal, vectors: dict) -> None:
    status = terminal.send({"cmd": "status"})
    report("status answers", status is not None, str(status))
    if not status or not status.get("setupMode"):
        report("terminal is in setup mode", False, "set the jumper D4-GND and restart")
        return

    expect_error(terminal, "factoryReset needs confirm", {"cmd": "factoryReset"}, "CONFIRM_REQUIRED")
    answer = terminal.send({"cmd": "factoryReset", "confirm": "ERASE"})
    report("factoryReset", answer == {"ok": True}, str(answer))
    status = terminal.send({"cmd": "status"})
    report("status after reset",
           status is not None and status["provisioned"] is False and status["tid"] is None
           and status["rid"] is None and status["label"] == "Lending Station"
           and status["clock"] == "UNTRUSTED" and status["proto"] == 1,
           str(status))

    expect_error(terminal, "provision before keygen", {"cmd": "provision", "bundle": bundle(vectors)},
                 "NO_IDENTITY_KEY")

    first = terminal.send({"cmd": "keygen"}, SLOW_TIMEOUT)
    public_key = (first or {}).get("publicKey", "")
    try:
        point = b64u_decode(public_key)
        ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), point)
        valid = len(public_key) == 87 and len(point) == 65 and point[0] == 4
    except ValueError:
        valid = False
    report("keygen returns a P-256 public key", valid, public_key)
    second = terminal.send({"cmd": "keygen"}, SLOW_TIMEOUT)
    report("keygen again returns the same key", second == first, str(second))

    expect_error(terminal, "invalid JSON", b"{cmd:status}", "BAD_JSON")
    expect_error(terminal, "JSON that is no object", b"[1,2]", "BAD_JSON")
    expect_error(terminal, "unknown command", {"cmd": "format"}, "UNKNOWN_COMMAND")
    expect_error(terminal, "missing cmd", {"command": "status"}, "UNKNOWN_COMMAND")
    expect_error(terminal, "line longer than 1024", b"{" + b" " * 1100 + b"}", "LINE_TOO_LONG")

    for negative in vectors["negative"]:
        if negative["kind"] != "public_key":
            continue
        keys = [{"kid": "tk-test", "publicKey": negative["public_b64u"]}]
        expect_error(terminal, f"backend key {negative['id']}",
                     {"cmd": "provision", "bundle": bundle(vectors, keys=keys)}, "BAD_PUBLIC_KEY")
    expect_error(terminal, "label with 21 characters",
                 {"cmd": "provision", "bundle": bundle(vectors), "label": "A" * 21}, "BAD_LABEL")
    expect_error(terminal, "time as string",
                 {"cmd": "provision", "bundle": {**bundle(vectors), "time": "1795698000"}}, "BAD_TIME")
    status = terminal.send({"cmd": "status"})
    report("rejected bundles stored nothing", status is not None and status["provisioned"] is False,
           str(status))

    answer = terminal.send({"cmd": "provision", "bundle": bundle(vectors), "label": "Box 01"},
                           SLOW_TIMEOUT)
    report("provision", answer == {"ok": True}, str(answer))
    check_provisioned(terminal, "status after provision")

    expect_error(terminal, "keygen when provisioned", {"cmd": "keygen"}, "ALREADY_PROVISIONED")
    expect_error(terminal, "provision for another terminal",
                 {"cmd": "provision", "bundle": bundle(vectors, tid=8)}, "OTHER_TERMINAL")
    answer = terminal.send({"cmd": "provision", "bundle": bundle(vectors)}, SLOW_TIMEOUT)
    report("provision again for the same terminal", answer == {"ok": True}, str(answer))
    check_provisioned(terminal, "label kept without label field")
    print(f"      terminal public key: {public_key}")


def check_provisioned(terminal: Terminal, name: str) -> None:
    status = terminal.send({"cmd": "status"})
    ok = (status is not None and status["provisioned"] is True and status["tid"] == 7
          and status["rid"] == 3 and status["label"] == "Box 01" and status["clock"] == "TRUSTED")
    report(name, ok, str(status))


def check_normal_mode(terminal: Terminal, vectors: dict) -> None:
    status = terminal.send({"cmd": "status"})
    report("status answers in normal mode", status is not None and status.get("setupMode") is False,
           str(status))
    expect_error(terminal, "keygen refused", {"cmd": "keygen"}, "SETUP_MODE_REQUIRED")
    expect_error(terminal, "provision refused", {"cmd": "provision", "bundle": bundle(vectors)},
                 "SETUP_MODE_REQUIRED")
    expect_error(terminal, "factoryReset refused", {"cmd": "factoryReset", "confirm": "ERASE"},
                 "SETUP_MODE_REQUIRED")
    check_provisioned(terminal, "configuration unchanged")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("port")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--after-restart", action="store_true")
    mode.add_argument("--normal-mode", action="store_true")
    args = parser.parse_args()
    vectors = json.loads(VECTORS.read_text(encoding="utf-8"))
    terminal = Terminal(args.port)
    if args.after_restart:
        check_provisioned(terminal, "state kept after restart")
    elif args.normal_mode:
        check_normal_mode(terminal, vectors)
    else:
        check_setup_mode(terminal, vectors)
    failed = [r for r in results if not r[1]]
    print(f"{len(results)} checks, {len(failed)} failures")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
