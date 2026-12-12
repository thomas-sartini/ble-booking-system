"""Builds the content of tools/ble-ref/ble-test-vectors.json (§17).

Everything is derived from the TEST-ONLY material in :mod:`bleref.testkeys`.
ECDSA signatures use RFC 6979 (deterministic) only so that the file is
reproducible; consumers must *verify* signatures, never compare them.
"""

from __future__ import annotations

import hashlib
import hmac
import json

from . import PROTOCOL_VERSION, testkeys as tk
from .crypto import (
    N,
    ecdh,
    gcm_encrypt,
    gcm_nonce,
    private_key_pem,
    private_scalar,
    public_b64u,
    public_bytes,
    raw_to_der,
    session_keys,
    sign_raw,
)
from .encoding import b64u_decode, b64u_encode, dkid, json_bytes
from .framing import chunk_message
from .protocol import (
    TYP_TICKET,
    TYP_UPDATE,
    jws_sign,
    make_receipt,
    proof_string,
    rcpt_string,
    ticket_claims,
    transcript,
    update_claims,
)

FORMAT_VERSION = 1
UPDATE_IAT = tk.CHECKIN_TIME - 30


def _sig(key, msg: bytes) -> bytes:
    return sign_raw(key, msg, deterministic=True)


def _key_entry(name: str, **extra) -> dict:
    k = tk.key(name)
    entry = {
        "label": tk.KEY_LABELS[name],
        "private_scalar_hex": private_scalar(k).hex(),
        "private_pkcs8_pem": private_key_pem(k),
        "public_b64u": public_b64u(k),
        "public_hex": public_bytes(k).hex(),
    }
    entry.update(extra)
    return entry


def _ticket_token(claims: dict, key_name: str = "backend", kid: str = tk.TEST_KID, typ: str = TYP_TICKET) -> str:
    return jws_sign(tk.key(key_name), kid, typ, claims, deterministic=True)


def _jws_custom(header: dict, claims: dict, key_name: str | None = "backend") -> str:
    si = b64u_encode(json_bytes(header)) + "." + b64u_encode(json_bytes(claims))
    sig = _sig(tk.key(key_name), si.encode("ascii")) if key_name else b""
    return si + "." + b64u_encode(sig)


def _flip(data: bytes, index: int, mask: int = 0x01) -> bytes:
    b = bytearray(data)
    b[index] ^= mask
    return bytes(b)


def build() -> dict:
    backend, terminal, device = tk.key("backend"), tk.key("terminal"), tk.key("device")
    app_eph, term_eph = tk.key("app_ephemeral"), tk.key("terminal_ephemeral")
    device_pub = public_b64u(device)
    device_dkid = dkid(public_bytes(device))

    # ------------------------------------------------------------ ticket (§6.1)
    claims = ticket_claims(tk.TICKET_JTI, tk.BID, tk.RID, tk.TID, device_pub, tk.BOOKING_END, tk.TICKET_IAT)
    ticket = _ticket_token(claims)
    t_header, t_payload, t_sig = ticket.split(".")

    # ------------------------------------------------------------ update (§6.2)
    u_claims = update_claims(tk.TID, UPDATE_IAT, 0)
    update = jws_sign(backend, tk.TEST_KID, TYP_UPDATE, u_claims, deterministic=True)

    # ------------------------------------------------------------ handshake (§8)
    app_epk, term_epk = public_b64u(app_eph), public_b64u(term_eph)
    app_n, term_n = b64u_encode(tk.APP_NONCE), b64u_encode(tk.TERMINAL_NONCE)
    tr = transcript(app_epk, term_epk, app_n, term_n, tk.TID, tk.RID)
    hs_sig = b64u_encode(_sig(terminal, tr.hs))
    z = ecdh(app_eph, term_eph.public_key())
    assert z == ecdh(term_eph, app_eph.public_key())
    k_a2t, k_t2a = session_keys(z, tr.th)
    hello = {"t": "HELLO", "v": PROTOCOL_VERSION, "epk": app_epk, "n": app_n}
    hello_ack = {"t": "HELLO_ACK", "v": PROTOCOL_VERSION, "tid": tk.TID, "rid": tk.RID, "epk": term_epk, "n": term_n, "sig": hs_sig}

    # ------------------------------------------------------------ proof (§9.4)
    c = b64u_encode(tk.CHALLENGE)
    p_str = proof_string(tr.th_b64u, c, tk.OP_CHECKIN, "CHECK_IN", tk.BID, tk.TID, tk.RID, tk.TICKET_JTI)
    p_sig = b64u_encode(_sig(device, p_str))
    c_out = b64u_encode(tk.CHECKOUT_CHALLENGE)
    p_out = proof_string(tr.th_b64u, c_out, tk.OP_CHECKOUT, "CHECK_OUT", tk.BID, tk.TID, tk.RID, None)
    c_q = b64u_encode(tk.QUERY_CHALLENGE)
    p_q = proof_string(tr.th_b64u, c_q, tk.OP_CHECKIN, "QUERY", tk.BID, tk.TID, tk.RID, None)

    # ------------------------------------------------------------ receipts (§9.6)
    def receipt(**kw):
        return make_receipt(terminal, tid=tk.TID, rid=tk.RID, deterministic=True, **kw)

    r_in = receipt(en=1, op=tk.OP_CHECKIN, act="CHECK_IN", bid=tk.BID, dkid=device_dkid, jti=tk.TICKET_JTI, ts=tk.CHECKIN_TIME, tq="T")
    r_out = receipt(en=2, op=tk.OP_CHECKOUT, act="CHECK_OUT", bid=tk.BID, dkid=device_dkid, jti=None, ts=tk.CHECKOUT_TIME, tq="T")
    r_auto = receipt(en=3, op=None, act="AUTO_END", bid=tk.BID, dkid=device_dkid, jti=None, ts=tk.BOOKING_END + 1200, tq="T")
    r_in_sig = b64u_decode(r_in["sig"], 64)
    high_s = r_in_sig[:32] + (N - int.from_bytes(r_in_sig[32:], "big")).to_bytes(32, "big")
    r_in_high_s = dict(r_in, sig=b64u_encode(high_s))

    # ------------------------------------------------------------ frames (§8.3): one complete check-in session
    a2t_plain = [
        {"t": "SYNC", "update": update},
        {"t": "AUTH_REQ", "op": tk.OP_CHECKIN, "act": "CHECK_IN", "ticket": ticket},
        {"t": "PROOF", "op": tk.OP_CHECKIN, "sig": p_sig},
    ]
    t2a_plain = [
        {"t": "SYNC_RESULT", "clock": "TRUSTED", "lastEvent": 0, "ack": 0, "receipts": []},
        {"t": "CHALLENGE", "c": c},
        {"t": "RESULT", "receipt": r_in},
    ]

    def frames(key: bytes, msgs: list[dict]) -> list[dict]:
        out = []
        for counter, m in enumerate(msgs):
            pt = json_bytes(m)
            out.append(
                {
                    "counter": counter,
                    "nonce_hex": gcm_nonce(counter).hex(),
                    "plaintext": pt.decode("utf-8"),
                    "ciphertext_tag_hex": gcm_encrypt(key, counter, pt).hex(),
                }
            )
        return out

    a2t = frames(k_a2t, a2t_plain)
    t2a = frames(k_t2a, t2a_plain)
    a2t_ct = [bytes.fromhex(f["ciphertext_tag_hex"]) for f in a2t]

    # ------------------------------------------------------------ framing (§7.3), informative
    hello_bytes = json_bytes(hello)

    # ------------------------------------------------------------ negative
    pub = public_bytes(device)
    x, y = pub[1:33], pub[33:]
    y_plus = (int.from_bytes(y, "big") + 1).to_bytes(32, "big")
    other_terminal = tk.key("other_terminal")
    other_device = tk.key("other_device")
    nonce_b64u = app_n  # 22 chars, decodes to 16 bytes
    alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    # 16 bytes use only the top 2 bits of the last character; set the lowest unused bit.
    non_canonical = nonce_b64u[:-1] + alphabet[alphabet.index(nonce_b64u[-1]) | 1]
    assert non_canonical != nonce_b64u

    def tclaims(**over):
        return dict(claims, **over)

    hs256_header = {"alg": "HS256", "kid": tk.TEST_KID, "typ": TYP_TICKET}
    hs256_si = b64u_encode(json_bytes(hs256_header)) + "." + t_payload
    hs256_token = hs256_si + "." + b64u_encode(hmac.new(public_bytes(backend), hs256_si.encode("ascii"), hashlib.sha256).digest())

    tampered_payload = b64u_encode(json_bytes(tclaims(bid=tk.BID + 1)))
    r_tampered = dict(r_in, en=5)
    r_bad_r = dict(r_in, sig=b64u_encode(bytes(32) + r_in_sig[32:]))
    r_bad_s = dict(r_in, sig=b64u_encode(r_in_sig[:32] + N.to_bytes(32, "big")))
    r_der = dict(r_in, sig=b64u_encode(raw_to_der(r_in_sig)))
    r_other_key = dict(r_in, sig=b64u_encode(_sig(other_terminal, rcpt_string(r_in))))

    other_tr = transcript(app_epk, term_epk, app_n, b64u_encode(bytes(16)), tk.TID, tk.RID)
    p_other_th = proof_string(other_tr.th_b64u, c, tk.OP_CHECKIN, "CHECK_IN", tk.BID, tk.TID, tk.RID, tk.TICKET_JTI)

    negative = [
        # public keys (§3.2, §3.3)
        {"id": "pubkey_not_on_curve", "kind": "public_key", "description": "device key with Y+1: not a P-256 point", "public_b64u": b64u_encode(b"\x04" + x + y_plus), "expect": "reject"},
        {"id": "pubkey_all_zero", "kind": "public_key", "description": "0x04 followed by 64 zero bytes", "public_b64u": b64u_encode(b"\x04" + bytes(64)), "expect": "reject"},
        {"id": "pubkey_compressed", "kind": "public_key", "description": "valid point but SEC1 compressed (33 bytes)", "public_b64u": b64u_encode(bytes([2 + (pub[64] & 1)]) + x), "expect": "reject"},
        {"id": "pubkey_bad_prefix", "kind": "public_key", "description": "65 bytes but first byte 0x05", "public_b64u": b64u_encode(b"\x05" + x + y), "expect": "reject"},
        # b64u (§3.2); valid form of all inputs decodes to the 16-byte app nonce
        {"id": "b64u_padding", "kind": "b64u", "description": "padding '=' present", "input": nonce_b64u + "==", "expect": "reject"},
        {"id": "b64u_plus", "kind": "b64u", "description": "'+' instead of '-'", "input": "+" + nonce_b64u[1:], "expect": "reject"},
        {"id": "b64u_slash", "kind": "b64u", "description": "'/' instead of '_'", "input": "/" + nonce_b64u[1:], "expect": "reject"},
        {"id": "b64u_whitespace", "kind": "b64u", "description": "space inside", "input": nonce_b64u[:10] + " " + nonce_b64u[10:], "expect": "reject"},
        {"id": "b64u_newline", "kind": "b64u", "description": "trailing newline", "input": nonce_b64u + "\n", "expect": "reject"},
        {"id": "b64u_non_canonical", "kind": "b64u", "description": "last character has a non-zero unused trailing bit (decodes to the same bytes)", "input": non_canonical, "expect": "reject"},
        {"id": "b64u_bad_length", "kind": "b64u", "description": "length mod 4 == 1", "input": nonce_b64u + "AAA", "expect": "reject"},
        # tickets (§3.3, §10.2): expect = terminal ERROR code; evaluate at now = ticket.now
        {"id": "jws_alg_none", "kind": "ticket", "description": "alg none, empty signature", "jws": _jws_custom({"alg": "none", "kid": tk.TEST_KID, "typ": TYP_TICKET}, claims, None), "expect": "TICKET_INVALID"},
        {"id": "jws_alg_hs256", "kind": "ticket", "description": "alg HS256, HMAC keyed with the backend public key bytes", "jws": hs256_token, "expect": "TICKET_INVALID"},
        {"id": "jws_alg_es384", "kind": "ticket", "description": "alg ES384 in header, otherwise valid ES256 signature over this header", "jws": _jws_custom({"alg": "ES384", "kid": tk.TEST_KID, "typ": TYP_TICKET}, claims), "expect": "TICKET_INVALID"},
        {"id": "jws_extra_header_member", "kind": "ticket", "description": "validly signed, header has an extra member 'jwk' (only alg, kid, typ allowed)", "jws": _jws_custom({"alg": "ES256", "kid": tk.TEST_KID, "typ": TYP_TICKET, "jwk": {"kty": "EC", "crv": "P-256"}}, claims), "expect": "TICKET_INVALID"},
        {"id": "jws_wrong_typ", "kind": "ticket", "description": "the valid terminal update presented as a ticket", "jws": update, "expect": "TICKET_INVALID"},
        {"id": "jws_unknown_kid", "kind": "ticket", "description": "kid tk-unknown (signed with the test backend key)", "jws": _ticket_token(claims, kid="tk-unknown"), "expect": "TICKET_INVALID"},
        {"id": "jws_two_parts", "kind": "ticket", "description": "signature part missing", "jws": t_header + "." + t_payload, "expect": "TICKET_INVALID"},
        {"id": "jws_four_parts", "kind": "ticket", "description": "extra part", "jws": ticket + "." + t_sig, "expect": "TICKET_INVALID"},
        {"id": "jws_payload_tampered", "kind": "ticket", "description": "bid changed, original signature kept", "jws": t_header + "." + tampered_payload + "." + t_sig, "expect": "TICKET_INVALID"},
        {"id": "jws_wrong_key", "kind": "ticket", "description": "signed with the device key instead of the backend key", "jws": _ticket_token(claims, key_name="device"), "expect": "TICKET_INVALID"},
        {"id": "jws_der_signature", "kind": "ticket", "description": "signature DER-encoded instead of raw r||s", "jws": t_header + "." + t_payload + "." + b64u_encode(raw_to_der(b64u_decode(t_sig))), "expect": "TICKET_INVALID"},
        {"id": "jws_padded_signature", "kind": "ticket", "description": "signature part with b64 padding", "jws": ticket + "==", "expect": "TICKET_INVALID"},
        {"id": "ticket_act_check_out", "kind": "ticket", "description": "validly signed, act CHECK_OUT", "jws": _ticket_token(tclaims(act="CHECK_OUT")), "expect": "TICKET_INVALID"},
        {"id": "ticket_missing_jti", "kind": "ticket", "description": "validly signed, claim jti missing", "jws": _ticket_token({k: v for k, v in claims.items() if k != "jti"}), "expect": "TICKET_INVALID"},
        {"id": "ticket_bid_string", "kind": "ticket", "description": "validly signed, bid is a string", "jws": _ticket_token(tclaims(bid=str(tk.BID))), "expect": "TICKET_INVALID"},
        {"id": "ticket_wrong_tid", "kind": "ticket", "description": "validly signed for terminal 8", "jws": _ticket_token(tclaims(tid=8)), "expect": "WRONG_TERMINAL"},
        {"id": "ticket_wrong_rid", "kind": "ticket", "description": "validly signed for resource 4", "jws": _ticket_token(tclaims(rid=4)), "expect": "WRONG_TERMINAL"},
        {"id": "ticket_dpk_invalid_point", "kind": "ticket", "description": "validly signed, dpk not on the curve", "jws": _ticket_token(tclaims(dpk=b64u_encode(b"\x04" + x + y_plus))), "expect": "TICKET_INVALID"},
        {"id": "ticket_expired", "kind": "ticket", "description": "now = exp + 31", "jws": ticket, "now": claims["exp"] + 31, "expect": "TICKET_EXPIRED"},
        {"id": "ticket_not_yet_valid", "kind": "ticket", "description": "now = nbf - 31", "jws": ticket, "now": claims["nbf"] - 31, "expect": "TICKET_NOT_YET_VALID"},
        # updates (§9.2, §10.6): ignored silently
        {"id": "update_wrong_tid", "kind": "update", "description": "validly signed for terminal 8", "jws": jws_sign(backend, tk.TEST_KID, TYP_UPDATE, update_claims(8, UPDATE_IAT, 0), deterministic=True), "expect": "ignored"},
        {"id": "update_wrong_key", "kind": "update", "description": "signed with the other terminal key", "jws": jws_sign(other_terminal, tk.TEST_KID, TYP_UPDATE, u_claims, deterministic=True), "expect": "ignored"},
        {"id": "update_ticket_typ", "kind": "update", "description": "the valid ticket presented as update", "jws": ticket, "expect": "ignored"},
        # frames (§8.3): decrypt with the given key and the expected counter → must fail
        {"id": "frame_wrong_counter", "kind": "frame", "description": "a2t frame #1 while counter 0 is expected", "key_hex": k_a2t.hex(), "expected_counter": 0, "data_hex": a2t_ct[1].hex(), "expect": "reject"},
        {"id": "frame_replay", "kind": "frame", "description": "a2t frame #0 replayed when counter 1 is expected", "key_hex": k_a2t.hex(), "expected_counter": 1, "data_hex": a2t_ct[0].hex(), "expect": "reject"},
        {"id": "frame_tag_bitflip", "kind": "frame", "description": "a2t frame #0, last tag bit flipped", "key_hex": k_a2t.hex(), "expected_counter": 0, "data_hex": _flip(a2t_ct[0], -1).hex(), "expect": "reject"},
        {"id": "frame_ciphertext_bitflip", "kind": "frame", "description": "a2t frame #0, first ciphertext byte xor 0x80", "key_hex": k_a2t.hex(), "expected_counter": 0, "data_hex": _flip(a2t_ct[0], 0, 0x80).hex(), "expect": "reject"},
        {"id": "frame_wrong_direction_key", "kind": "frame", "description": "a2t frame #0 decrypted with kT2A", "key_hex": k_t2a.hex(), "expected_counter": 0, "data_hex": a2t_ct[0].hex(), "expect": "reject"},
        {"id": "frame_truncated_tag", "kind": "frame", "description": "a2t frame #0 with the last tag byte removed", "key_hex": k_a2t.hex(), "expected_counter": 0, "data_hex": a2t_ct[0][:-1].hex(), "expect": "reject"},
        # signatures outside JWS (§3.3, §8.1, §9.4, §9.6)
        {"id": "receipt_tampered", "kind": "receipt", "description": "en changed after signing", "receipt": r_tampered, "expect": "reject"},
        {"id": "receipt_sig_r_zero", "kind": "receipt", "description": "r = 0", "receipt": r_bad_r, "expect": "reject"},
        {"id": "receipt_sig_s_eq_n", "kind": "receipt", "description": "s = n", "receipt": r_bad_s, "expect": "reject"},
        {"id": "receipt_sig_der", "kind": "receipt", "description": "signature DER-encoded instead of raw r||s", "receipt": r_der, "expect": "reject"},
        {"id": "receipt_other_terminal", "kind": "receipt", "description": "valid signature by another terminal key", "receipt": r_other_key, "expect": "reject"},
        {"id": "handshake_fake_terminal", "kind": "handshake", "description": "HS signed by another terminal key: app must disconnect", "hs": tr.hs.decode(), "sig": b64u_encode(_sig(other_terminal, tr.hs)), "expect": "reject"},
        {"id": "proof_other_session", "kind": "proof", "description": "valid device signature over a PROOF string with another th (replayed proof)", "proof_string": p_str.decode(), "sig": b64u_encode(_sig(device, p_other_th)), "expect": "PROOF_INVALID"},
        {"id": "proof_other_device", "kind": "proof", "description": "correct PROOF string signed by another device key", "proof_string": p_str.decode(), "sig": b64u_encode(_sig(other_device, p_str)), "expect": "PROOF_INVALID"},
        # framing (§7.3): receiver must drop the connection
        {"id": "framing_no_first", "kind": "framing", "description": "first chunk lacks FIRST", "chunks_hex": [(bytes([0x02]) + b"\x00\x02{}").hex()], "expect": "reject"},
        {"id": "framing_length_over_2048", "kind": "framing", "description": "announced length 2049", "chunks_hex": [(bytes([0x01]) + (2049).to_bytes(2, "big") + b"{").hex()], "expect": "reject"},
        {"id": "framing_reserved_bits", "kind": "framing", "description": "FIRST|LAST plus reserved bit 2 set", "chunks_hex": [(bytes([0x07]) + b"\x00\x02{}").hex()], "expect": "reject"},
        {"id": "framing_first_in_progress", "kind": "framing", "description": "second FIRST chunk while a message is in progress", "chunks_hex": [(bytes([0x01]) + b"\x00\x04{}").hex(), (bytes([0x01]) + b"\x00\x02{}").hex()], "expect": "reject"},
        {"id": "framing_last_short", "kind": "framing", "description": "LAST chunk after 2 of 4 announced bytes", "chunks_hex": [(bytes([0x03]) + b"\x00\x04{}").hex()], "expect": "reject"},
        {"id": "framing_length_exceeded", "kind": "framing", "description": "announced 2 bytes, 3 bytes delivered", "chunks_hex": [(bytes([0x01]) + b"\x00\x02" + b"{").hex(), (bytes([0x02]) + b"}}").hex()], "expect": "reject"},
    ]

    return {
        "WARNING": tk.WARNING,
        "format": FORMAT_VERSION,
        "protocol": "BLEBK1",
        "contract": "docs/api/ble-protocol.md (v0.4)",
        "generator": "tools/ble-ref/generate_vectors.py",
        "notes": [
            "All keys, nonces and IDs are TEST-ONLY and public.",
            "ECDSA signatures are RFC 6979 deterministic only to keep this file reproducible. Verify them; never compare signature bytes.",
            "HKDF and AES-GCM outputs (handshake.Z/kA2T/kT2A, frames.*.ciphertext_tag_hex) must match byte for byte.",
            "Binary values used on the wire are b64u (no padding); internal byte values are lowercase hex.",
            "JSON strings in 'plaintext', 'hs', 'string' and 'json' fields are the exact UTF-8 bytes that were signed or encrypted.",
        ],
        "scenario": {
            "tid": tk.TID,
            "rid": tk.RID,
            "bid": tk.BID,
            "deviceId": tk.DEVICE_ID,
            "booking_start": tk.BOOKING_START,
            "booking_end": tk.BOOKING_END,
            "checkin_time": tk.CHECKIN_TIME,
            "checkout_time": tk.CHECKOUT_TIME,
        },
        "keys": {
            "backend": _key_entry("backend", kid=tk.TEST_KID),
            "terminal": _key_entry("terminal", tid=tk.TID),
            "device": _key_entry("device", dkid=device_dkid),
            "app_ephemeral": _key_entry("app_ephemeral"),
            "terminal_ephemeral": _key_entry("terminal_ephemeral"),
        },
        "ticket": {
            "header": {"alg": "ES256", "kid": tk.TEST_KID, "typ": TYP_TICKET},
            "claims": claims,
            "jws": ticket,
            "signing_input": t_header + "." + t_payload,
            "verify_with": "keys.backend",
            "now": tk.CHECKIN_TIME,
            "time_checks": [
                {"now": claims["nbf"] - 31, "expect": "TICKET_NOT_YET_VALID"},
                {"now": claims["nbf"] - 30, "expect": "valid"},
                {"now": claims["exp"] + 30, "expect": "valid"},
                {"now": claims["exp"] + 31, "expect": "TICKET_EXPIRED"},
            ],
        },
        "handshake": {
            "hello": json_bytes(hello).decode(),
            "hello_ack": json_bytes(hello_ack).decode(),
            "app_nonce_b64u": app_n,
            "terminal_nonce_b64u": term_n,
            "hs": tr.hs.decode(),
            "hs_sig_b64u": hs_sig,
            "hs_sig_verify_with": "keys.terminal",
            "th_hex": tr.th.hex(),
            "th_b64u": tr.th_b64u,
            "Z_hex": z.hex(),
            "hkdf": {"hash": "SHA-256", "ikm": "Z", "salt": "th (32 raw bytes)", "info_a2t": "BLEBK1 a2t", "info_t2a": "BLEBK1 t2a", "length": 16},
            "kA2T_hex": k_a2t.hex(),
            "kT2A_hex": k_t2a.hex(),
        },
        "frames": {
            "description": "A complete encrypted check-in session after the handshake above (AES-128-GCM, empty AAD).",
            "app_to_terminal": {"key": "kA2T", "messages": a2t},
            "terminal_to_app": {"key": "kT2A", "messages": t2a},
        },
        "proof": {
            "challenge_b64u": c,
            "th_b64u": tr.th_b64u,
            "string": p_str.decode(),
            "sig_b64u": p_sig,
            "verify_with": "keys.device (= ticket.claims.dpk)",
            "variants": [
                {"name": "check_out", "challenge_b64u": c_out, "string": p_out.decode(), "sig_b64u": b64u_encode(_sig(device, p_out))},
                {"name": "query", "challenge_b64u": c_q, "string": p_q.decode(), "sig_b64u": b64u_encode(_sig(device, p_q))},
            ],
            "variants_note": "Variants reuse handshake.th_b64u for brevity; in reality each connection has its own th.",
        },
        "receipt": {
            "json": r_in,
            "string": rcpt_string(r_in).decode(),
            "verify_with": "keys.terminal",
            "high_s_variant": {"description": "same receipt with s replaced by n - s; MUST be accepted (§3.3)", "json": r_in_high_s},
            "variants": [
                {"name": "check_out", "json": r_out, "string": rcpt_string(r_out).decode()},
                {"name": "auto_end", "json": r_auto, "string": rcpt_string(r_auto).decode()},
            ],
        },
        "update": {
            "header": {"alg": "ES256", "kid": tk.TEST_KID, "typ": TYP_UPDATE},
            "claims": u_claims,
            "jws": update,
            "verify_with": "keys.backend",
        },
        "framing": {
            "description": "Informative (§7.3). handshake.hello split with chunk size 20 (MTU 23) and 244 (MTU 247).",
            "message_hex": hello_bytes.hex(),
            "chunk_size_20": [ch.hex() for ch in chunk_message(hello_bytes, 20)],
            "chunk_size_244": [ch.hex() for ch in chunk_message(hello_bytes, 244)],
        },
        "negative": negative,
    }


def dumps(vectors: dict) -> str:
    return json.dumps(vectors, indent=2, ensure_ascii=False) + "\n"
