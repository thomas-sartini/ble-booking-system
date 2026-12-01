"""Encodings and field validation (§3)."""

from __future__ import annotations

import base64
import hashlib
import json
import re
from typing import Any

_B64U_ALPHABET = re.compile(r"\A[A-Za-z0-9_-]*\Z")
_UUID_V4 = re.compile(r"\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\Z")
_KID = re.compile(r"\A[a-z0-9-]{1,32}\Z")

INT64_MAX = 2**63 - 1


class EncodingError(ValueError):
    """A value does not follow the §3 encoding rules."""


def b64u_encode(data: bytes) -> str:
    """base64url without padding (§3.2)."""
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64u_decode(text: str, length: int | None = None) -> bytes:
    """Strict base64url decoder (§3.2).

    Rejects padding, ``+``, ``/``, whitespace and any other character outside
    the URL-safe alphabet, ``length mod 4 == 1``, and non-canonical strings
    whose unused trailing bits are not zero (v0.4).
    If ``length`` is given, the decoded value must have exactly that many bytes.
    """
    if not isinstance(text, str):
        raise EncodingError("b64u value must be a string")
    if not _B64U_ALPHABET.match(text):
        raise EncodingError("b64u contains padding, '+', '/', whitespace or other invalid characters")
    if len(text) % 4 == 1:
        raise EncodingError("b64u has an impossible length")
    data = base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))
    if b64u_encode(data) != text:
        raise EncodingError("b64u is not canonical (unused trailing bits are not zero)")
    if length is not None and len(data) != length:
        raise EncodingError(f"b64u value must decode to {length} bytes, got {len(data)}")
    return data


def sha256(data: bytes) -> bytes:
    return hashlib.sha256(data).digest()


def dkid(public_key65: bytes) -> str:
    """Device key ID: ``b64u(SHA-256(devicePublicKey65)[0..16])`` (§3.1)."""
    if len(public_key65) != 65:
        raise EncodingError("device public key must be 65 bytes")
    return b64u_encode(sha256(public_key65)[:16])


def is_uuid_v4(value: Any) -> bool:
    """UUID v4, lowercase, 36 chars (§3.1)."""
    return isinstance(value, str) and bool(_UUID_V4.match(value))


def is_kid(value: Any) -> bool:
    return isinstance(value, str) and bool(_KID.match(value))


def is_int(value: Any, minimum: int | None = None) -> bool:
    """JSON integer (int64). ``bool`` is not an integer here."""
    if isinstance(value, bool) or not isinstance(value, int):
        return False
    if not (-(2**63) <= value <= INT64_MAX):
        return False
    return minimum is None or value >= minimum


def json_bytes(obj: dict) -> bytes:
    """Compact UTF-8 JSON in insertion order. Used for everything this tool sends."""
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def parse_json_object(data: bytes) -> dict:
    """UTF-8 JSON object without BOM (§3.2)."""
    if data.startswith(b"\xef\xbb\xbf"):
        raise EncodingError("JSON must not start with a BOM")
    try:
        obj = json.loads(data.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise EncodingError(f"invalid JSON: {exc}") from exc
    if not isinstance(obj, dict):
        raise EncodingError("JSON message must be an object")
    return obj


def signing_value(value: Any) -> str:
    """Render one field of a signing string (§4)."""
    if value is None:
        return "-"
    if isinstance(value, bool):
        raise EncodingError("booleans are not allowed in signing strings")
    if isinstance(value, int):
        return str(value)
    if isinstance(value, (bytes, bytearray)):
        return b64u_encode(bytes(value))
    if isinstance(value, str):
        if "|" in value:
            raise EncodingError("signing string fields must not contain '|'")
        return value
    raise EncodingError(f"unsupported signing string value: {type(value).__name__}")
