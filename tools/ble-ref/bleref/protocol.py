"""Signing strings (§4), backend-signed JWS objects (§6, §3.3) and receipts (§9.6)."""

from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any, Mapping

from cryptography.hazmat.primitives.asymmetric import ec

from . import PREFIX, PROTOCOL_VERSION
from .crypto import sign_raw, verify_raw
from .encoding import (
    EncodingError,
    b64u_decode,
    b64u_encode,
    is_int,
    is_kid,
    is_uuid_v4,
    json_bytes,
    sha256,
    signing_value,
)

TYP_TICKET = "bk-ticket+jwt"
TYP_UPDATE = "bk-update+jwt"

TICKET_TTL = 1800  # §6.1
TICKET_END_MARGIN = 600  # §6.1, bend - 10 min
CLOCK_SKEW = 30  # §10.2

ACTS_RECEIPT = ("CHECK_IN", "CHECK_OUT", "AUTO_END")
ACTS_AUTH = ("CHECK_IN", "CHECK_OUT", "QUERY")


# ================================================================ signing strings (§4)


def _join(*fields: Any) -> bytes:
    return "|".join([PREFIX, *(signing_value(f) for f in fields)]).encode("utf-8")


def hs_string(app_epk: str, term_epk: str, app_nonce: str, term_nonce: str, tid: int, rid: int) -> bytes:
    """``BLEBK1|HS|<appEpk>|<termEpk>|<appNonce>|<termNonce>|<tid>|<rid>``; binary values as b64u."""
    return _join("HS", app_epk, term_epk, app_nonce, term_nonce, tid, rid)


def transcript_hash(hs: bytes) -> bytes:
    """``th`` as raw bytes (HKDF salt, §8.2)."""
    return sha256(hs)


def th_b64u(hs: bytes) -> str:
    """``th`` as it appears in the PROOF string (§4)."""
    return b64u_encode(sha256(hs))


def proof_string(th: str, c: str, op: str, act: str, bid: int, tid: int, rid: int, jti: str | None) -> bytes:
    """``BLEBK1|PROOF|<th>|<c>|<op>|<act>|<bid>|<tid>|<rid>|<jti or ->``."""
    return _join("PROOF", th, c, op, act, bid, tid, rid, jti)


def rcpt_string(r: Mapping[str, Any]) -> bytes:
    """``BLEBK1|RCPT|<tid>|<rid>|<en>|<op or ->|<act>|<bid>|<dkid>|<jti or ->|<ts>|<tq>``.

    Receipts carry ``"-"`` literally for a missing ``op``/``jti``, so the value is used as is.
    """
    return _join("RCPT", r["tid"], r["rid"], r["en"], r["op"], r["act"], r["bid"], r["dkid"], r["jti"], r["ts"], r["tq"])


# ================================================================ JWS (§6, §3.3)


class JwsError(ValueError):
    """JWS rejected. ``reason`` is a short machine-readable string."""

    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


def jws_sign(key: ec.EllipticCurvePrivateKey, kid: str, typ: str, claims: Mapping[str, Any], deterministic: bool = False) -> str:
    header = {"alg": "ES256", "kid": kid, "typ": typ}
    signing_input = b64u_encode(json_bytes(header)) + "." + b64u_encode(json_bytes(dict(claims)))
    sig = sign_raw(key, signing_input.encode("ascii"), deterministic=deterministic)
    return signing_input + "." + b64u_encode(sig)


def jws_verify(token: str, typ: str, keys: Mapping[str, ec.EllipticCurvePublicKey]) -> tuple[dict, dict]:
    """Verify a JWS compact token. Returns ``(header, claims)``.

    Checks (§3.3): exactly 3 parts, strict b64u, ``alg == "ES256"``, expected
    ``typ``, known ``kid``, no other header members (v0.4), raw 64-byte
    signature with r, s in [1, n-1].
    """
    if not isinstance(token, str):
        raise JwsError("not a string")
    parts = token.split(".")
    if len(parts) != 3:
        raise JwsError("JWS must have exactly 3 parts")
    try:
        header_raw = b64u_decode(parts[0])
        payload_raw = b64u_decode(parts[1])
        sig = b64u_decode(parts[2])
    except EncodingError as exc:
        raise JwsError(f"bad b64u: {exc}") from exc
    try:
        header = json.loads(header_raw.decode("utf-8"))
        claims = json.loads(payload_raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise JwsError("header or payload is not JSON") from exc
    if not isinstance(header, dict) or not isinstance(claims, dict):
        raise JwsError("header and payload must be JSON objects")
    if set(header) != {"alg", "kid", "typ"}:
        raise JwsError("header must contain exactly alg, kid, typ")
    if header.get("alg") != "ES256":
        raise JwsError("alg must be ES256")
    if header.get("typ") != typ:
        raise JwsError(f"typ must be {typ}")
    kid = header.get("kid")
    if not is_kid(kid) or kid not in keys:
        raise JwsError("unknown kid")
    if not verify_raw(keys[kid], (parts[0] + "." + parts[1]).encode("ascii"), sig):
        raise JwsError("signature invalid")
    return header, claims


# ---------------------------------------------------------------- ticket (§6.1)


def ticket_claims(jti: str, bid: int, rid: int, tid: int, dpk: str, bend: int, iat: int) -> dict:
    return {
        "jti": jti,
        "bid": bid,
        "rid": rid,
        "tid": tid,
        "act": "CHECK_IN",
        "dpk": dpk,
        "bend": bend,
        "iat": iat,
        "nbf": iat,
        "exp": min(iat + TICKET_TTL, bend - TICKET_END_MARGIN),
    }


def ticket_format_ok(c: Mapping[str, Any]) -> bool:
    """Required claims present with the right types (``act`` is checked separately)."""
    return (
        is_uuid_v4(c.get("jti"))
        and all(is_int(c.get(k)) for k in ("bid", "rid", "tid", "bend", "iat", "nbf", "exp"))
        and isinstance(c.get("act"), str)
        and isinstance(c.get("dpk"), str)
    )


def update_claims(tid: int, iat: int, ack: int) -> dict:
    return {"tid": tid, "iat": iat, "ack": ack}


def update_format_ok(c: Mapping[str, Any]) -> bool:
    return is_int(c.get("tid")) and is_int(c.get("iat")) and is_int(c.get("ack"), 0)


# ================================================================ receipts (§9.6)


def make_receipt(
    key: ec.EllipticCurvePrivateKey,
    *,
    tid: int,
    rid: int,
    en: int,
    op: str | None,
    act: str,
    bid: int,
    dkid: str,
    jti: str | None,
    ts: int,
    tq: str,
    deterministic: bool = False,
) -> dict:
    r = {
        "v": PROTOCOL_VERSION,
        "tid": tid,
        "rid": rid,
        "en": en,
        "op": op or "-",
        "act": act,
        "bid": bid,
        "dkid": dkid,
        "jti": jti or "-",
        "ts": ts,
        "tq": tq,
    }
    r["sig"] = b64u_encode(sign_raw(key, rcpt_string(r), deterministic=deterministic))
    return r


def receipt_format_ok(r: Any) -> bool:
    if not isinstance(r, dict):
        return False
    if r.get("v") != PROTOCOL_VERSION or isinstance(r.get("v"), bool):
        return False
    if not (is_int(r.get("tid")) and is_int(r.get("rid")) and is_int(r.get("en"), 1) and is_int(r.get("bid")) and is_int(r.get("ts"))):
        return False
    if r.get("act") not in ACTS_RECEIPT or r.get("tq") not in ("T", "U"):
        return False
    op, jti = r.get("op"), r.get("jti")
    if not (op == "-" or is_uuid_v4(op)) or not (jti == "-" or is_uuid_v4(jti)):
        return False
    if r["act"] == "AUTO_END" and (op != "-" or jti != "-"):
        return False
    if r["act"] == "CHECK_IN" and (op == "-" or jti == "-"):
        return False
    if r["act"] == "CHECK_OUT" and (op == "-" or jti != "-"):
        return False
    dk = r.get("dkid")
    if not isinstance(dk, str) or len(dk) != 22:
        return False
    try:
        b64u_decode(dk, 16)
        b64u_decode(r.get("sig"), 64)
    except EncodingError:
        return False
    return True


def verify_receipt(r: Any, terminal_key: ec.EllipticCurvePublicKey) -> bool:
    if not receipt_format_ok(r):
        return False
    return verify_raw(terminal_key, rcpt_string(r), b64u_decode(r["sig"], 64))


@dataclass
class HandshakeTranscript:
    hs: bytes
    th: bytes  # raw
    th_b64u: str


def transcript(app_epk: str, term_epk: str, app_nonce: str, term_nonce: str, tid: int, rid: int) -> HandshakeTranscript:
    hs = hs_string(app_epk, term_epk, app_nonce, term_nonce, tid, rid)
    return HandshakeTranscript(hs=hs, th=transcript_hash(hs), th_b64u=th_b64u(hs))
