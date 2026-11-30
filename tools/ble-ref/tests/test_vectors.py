"""The reference implementation verifies its own vector file (positive cases)."""

import hashlib
import hmac
import json

from bleref import vectors as vec
from bleref.crypto import (
    ecdh,
    gcm_decrypt,
    gcm_encrypt,
    gcm_nonce,
    load_private_key_pem,
    load_public_key_b64u,
    private_scalar,
    public_b64u,
    session_keys,
    verify_b64u,
)
from bleref.encoding import b64u_decode, b64u_encode, dkid, json_bytes
from bleref.framing import Reassembler
from bleref.protocol import (
    TYP_TICKET,
    TYP_UPDATE,
    jws_verify,
    proof_string,
    rcpt_string,
    transcript,
    verify_receipt,
)


def _hkdf_stdlib(ikm: bytes, salt: bytes, info: bytes, length: int) -> bytes:
    """Independent RFC 5869 implementation to cross-check the library."""
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    okm, t, i = b"", b"", 1
    while len(okm) < length:
        t = hmac.new(prk, t + info + bytes([i]), hashlib.sha256).digest()
        okm += t
        i += 1
    return okm[:length]


def test_file_is_up_to_date(vectors):
    assert vectors == json.loads(vec.dumps(vec.build())), "run generate_vectors.py"


def test_test_only_marker(vectors):
    assert "TEST-ONLY" in vectors["WARNING"]
    assert vectors["keys"]["backend"]["kid"] == "tk-test"


def test_keys_consistent(vectors):
    for name, k in vectors["keys"].items():
        priv = load_private_key_pem(k["private_pkcs8_pem"].encode())
        assert private_scalar(priv).hex() == k["private_scalar_hex"], name
        assert public_b64u(priv) == k["public_b64u"], name
        assert len(k["public_b64u"]) == 87
        assert b64u_decode(k["public_b64u"]).hex() == k["public_hex"]
        load_public_key_b64u(k["public_b64u"])
    dev = vectors["keys"]["device"]
    assert dkid(b64u_decode(dev["public_b64u"])) == dev["dkid"]
    assert len(dev["dkid"]) == 22


def _backend(vectors):
    k = vectors["keys"]["backend"]
    return {k["kid"]: load_public_key_b64u(k["public_b64u"])}


def test_ticket(vectors):
    t = vectors["ticket"]
    header, claims = jws_verify(t["jws"], TYP_TICKET, _backend(vectors))
    assert header == t["header"]
    assert claims == t["claims"]
    assert t["jws"].startswith(t["signing_input"] + ".")
    assert len(t["jws"]) <= 1024
    c = claims
    assert c["nbf"] == c["iat"]
    assert c["exp"] == min(c["iat"] + 1800, c["bend"] - 600)
    assert c["dpk"] == vectors["keys"]["device"]["public_b64u"]


def test_update(vectors):
    u = vectors["update"]
    header, claims = jws_verify(u["jws"], TYP_UPDATE, _backend(vectors))
    assert header == u["header"] and claims == u["claims"]
    assert len(u["jws"]) <= 512


def test_handshake(vectors):
    h, k = vectors["handshake"], vectors["keys"]
    hello, ack = json.loads(h["hello"]), json.loads(h["hello_ack"])
    assert hello["epk"] == k["app_ephemeral"]["public_b64u"]
    assert ack["epk"] == k["terminal_ephemeral"]["public_b64u"]
    tr = transcript(hello["epk"], ack["epk"], hello["n"], ack["n"], ack["tid"], ack["rid"])
    assert tr.hs.decode() == h["hs"]
    assert tr.th.hex() == h["th_hex"] and tr.th_b64u == h["th_b64u"]
    assert hashlib.sha256(h["hs"].encode()).hexdigest() == h["th_hex"]
    assert ack["sig"] == h["hs_sig_b64u"]
    assert verify_b64u(load_public_key_b64u(k["terminal"]["public_b64u"]), h["hs"].encode(), h["hs_sig_b64u"])

    app = load_private_key_pem(k["app_ephemeral"]["private_pkcs8_pem"].encode())
    term = load_private_key_pem(k["terminal_ephemeral"]["private_pkcs8_pem"].encode())
    z = ecdh(app, term.public_key())
    assert z.hex() == h["Z_hex"] == ecdh(term, app.public_key()).hex()
    a2t, t2a = session_keys(z, tr.th)
    assert a2t.hex() == h["kA2T_hex"] and t2a.hex() == h["kT2A_hex"]
    assert _hkdf_stdlib(z, tr.th, b"BLEBK1 a2t", 16).hex() == h["kA2T_hex"]
    assert _hkdf_stdlib(z, tr.th, b"BLEBK1 t2a", 16).hex() == h["kT2A_hex"]


def test_frames(vectors):
    h = vectors["handshake"]
    keys = {"kA2T": bytes.fromhex(h["kA2T_hex"]), "kT2A": bytes.fromhex(h["kT2A_hex"])}
    for direction in ("app_to_terminal", "terminal_to_app"):
        d = vectors["frames"][direction]
        key = keys[d["key"]]
        assert len(d["messages"]) == 3
        for i, f in enumerate(d["messages"]):
            assert f["counter"] == i
            assert f["nonce_hex"] == gcm_nonce(i).hex() == "00000000" + i.to_bytes(8, "big").hex()
            pt = f["plaintext"].encode()
            assert gcm_encrypt(key, i, pt).hex() == f["ciphertext_tag_hex"]
            assert gcm_decrypt(key, i, bytes.fromhex(f["ciphertext_tag_hex"])) == pt
            assert len(bytes.fromhex(f["ciphertext_tag_hex"])) == len(pt) + 16


def test_proof(vectors):
    p, t = vectors["proof"], vectors["ticket"]["claims"]
    op = json.loads(vectors["frames"]["app_to_terminal"]["messages"][2]["plaintext"])["op"]
    s = proof_string(p["th_b64u"], p["challenge_b64u"], op, "CHECK_IN", t["bid"], t["tid"], t["rid"], t["jti"])
    assert s.decode() == p["string"]
    assert len(b64u_decode(p["challenge_b64u"])) == 32
    dpk = load_public_key_b64u(t["dpk"])
    assert verify_b64u(dpk, p["string"].encode(), p["sig_b64u"])
    for v in p["variants"]:
        assert verify_b64u(dpk, v["string"].encode(), v["sig_b64u"]), v["name"]
        parts = v["string"].split("|")
        assert parts[-1] == "-" and parts[3] == v["challenge_b64u"]


def test_receipts(vectors):
    r = vectors["receipt"]
    key = load_public_key_b64u(vectors["keys"]["terminal"]["public_b64u"])
    assert rcpt_string(r["json"]).decode() == r["string"]
    assert verify_receipt(r["json"], key)
    assert verify_receipt(r["high_s_variant"]["json"], key)
    for v in r["variants"]:
        assert rcpt_string(v["json"]).decode() == v["string"]
        assert verify_receipt(v["json"], key), v["name"]
    auto = next(v for v in r["variants"] if v["name"] == "auto_end")["json"]
    assert auto["op"] == "-" and auto["jti"] == "-"


def test_frames_carry_the_other_vectors(vectors):
    a2t = [json.loads(m["plaintext"]) for m in vectors["frames"]["app_to_terminal"]["messages"]]
    t2a = [json.loads(m["plaintext"]) for m in vectors["frames"]["terminal_to_app"]["messages"]]
    assert a2t[0]["update"] == vectors["update"]["jws"]
    assert a2t[1]["ticket"] == vectors["ticket"]["jws"]
    assert a2t[2]["sig"] == vectors["proof"]["sig_b64u"]
    assert t2a[1]["c"] == vectors["proof"]["challenge_b64u"]
    assert t2a[2]["receipt"] == vectors["receipt"]["json"]


def test_framing_examples(vectors):
    f = vectors["framing"]
    msg = bytes.fromhex(f["message_hex"])
    assert msg.decode() == vectors["handshake"]["hello"]
    for size in (20, 244):
        chunks = [bytes.fromhex(c) for c in f[f"chunk_size_{size}"]]
        assert all(len(c) <= size for c in chunks)
        r = Reassembler()
        out = [r.feed(c) for c in chunks]
        assert out[-1] == msg and all(o is None for o in out[:-1])
    assert bytes.fromhex(f["chunk_size_244"][0])[0] == 0x03


def test_b64u_roundtrip():
    for n in range(0, 70):
        data = bytes(range(n))
        enc = b64u_encode(data)
        assert "=" not in enc
        assert b64u_decode(enc) == data


def test_json_compact():
    assert json_bytes({"t": "SYNC"}) == b'{"t":"SYNC"}'
