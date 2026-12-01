"""Crypto suite (§4, §8.2, §8.3): P-256 keys, raw ECDSA, ECDH, HKDF, AES-128-GCM."""

from __future__ import annotations

from cryptography.exceptions import InvalidSignature, InvalidTag
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import (
    decode_dss_signature,
    encode_dss_signature,
)
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

from .encoding import EncodingError, b64u_decode, b64u_encode

CURVE = ec.SECP256R1()
# Order of the P-256 group.
N = 0xFFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551


class CryptoError(ValueError):
    """Invalid key, signature or ciphertext."""


# ---------------------------------------------------------------- keys


def private_key_from_scalar(scalar: int) -> ec.EllipticCurvePrivateKey:
    if not 1 <= scalar < N:
        raise CryptoError("private scalar out of range")
    return ec.derive_private_key(scalar, CURVE)


def private_scalar(key: ec.EllipticCurvePrivateKey) -> bytes:
    return key.private_numbers().private_value.to_bytes(32, "big")


def generate_private_key() -> ec.EllipticCurvePrivateKey:
    return ec.generate_private_key(CURVE)


def public_bytes(key: ec.EllipticCurvePrivateKey | ec.EllipticCurvePublicKey) -> bytes:
    """SEC1 uncompressed, 65 bytes (§3.2)."""
    if isinstance(key, ec.EllipticCurvePrivateKey):
        key = key.public_key()
    return key.public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)


def public_b64u(key) -> str:
    return b64u_encode(public_bytes(key))


def load_public_key(data: bytes) -> ec.EllipticCurvePublicKey:
    """Parse and validate a 65-byte uncompressed P-256 point (§3.3)."""
    if len(data) != 65 or data[0] != 0x04:
        raise CryptoError("public key must be 65 bytes, uncompressed (0x04 || X || Y)")
    try:
        # from_encoded_point checks that the point is on the curve.
        return ec.EllipticCurvePublicKey.from_encoded_point(CURVE, data)
    except ValueError as exc:
        raise CryptoError(f"public key is not a valid P-256 point: {exc}") from exc


def load_public_key_b64u(text: str) -> ec.EllipticCurvePublicKey:
    try:
        return load_public_key(b64u_decode(text, 65))
    except EncodingError as exc:
        raise CryptoError(str(exc)) from exc


def private_key_pem(key: ec.EllipticCurvePrivateKey) -> str:
    return key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode("ascii")


def load_private_key_pem(pem: bytes) -> ec.EllipticCurvePrivateKey:
    key = serialization.load_pem_private_key(pem, password=None)
    if not isinstance(key, ec.EllipticCurvePrivateKey) or key.curve.name != CURVE.name:
        raise CryptoError("private key must be an EC P-256 key")
    return key


# ---------------------------------------------------------------- signatures


def sign_raw(key: ec.EllipticCurvePrivateKey, message: bytes, deterministic: bool = False) -> bytes:
    """ECDSA-SHA256, raw ``r || s`` (64 bytes, §3.2).

    ``deterministic=True`` uses RFC 6979 so that generated vector files are
    reproducible. Receivers must accept any valid signature.
    """
    der = key.sign(message, ec.ECDSA(hashes.SHA256(), deterministic_signing=deterministic))
    r, s = decode_dss_signature(der)
    return r.to_bytes(32, "big") + s.to_bytes(32, "big")


def verify_raw(public_key: ec.EllipticCurvePublicKey, message: bytes, signature: bytes) -> bool:
    """Verify a raw ``r || s`` signature. ``r`` and ``s`` must be in [1, n-1] (§3.3)."""
    if len(signature) != 64:
        return False
    r = int.from_bytes(signature[:32], "big")
    s = int.from_bytes(signature[32:], "big")
    if not (1 <= r < N and 1 <= s < N):
        return False
    try:
        public_key.verify(encode_dss_signature(r, s), message, ec.ECDSA(hashes.SHA256()))
        return True
    except InvalidSignature:
        return False


def verify_b64u(public_key: ec.EllipticCurvePublicKey, message: bytes, signature_b64u) -> bool:
    try:
        sig = b64u_decode(signature_b64u, 64)
    except EncodingError:
        return False
    return verify_raw(public_key, message, sig)


def der_to_raw(der: bytes) -> bytes:
    """Convert platform DER output (Java, Android Keystore) to raw ``r || s``."""
    r, s = decode_dss_signature(der)
    return r.to_bytes(32, "big") + s.to_bytes(32, "big")


def raw_to_der(raw: bytes) -> bytes:
    return encode_dss_signature(int.from_bytes(raw[:32], "big"), int.from_bytes(raw[32:], "big"))


# ---------------------------------------------------------------- key agreement and channel


def ecdh(private_key: ec.EllipticCurvePrivateKey, peer_public: ec.EllipticCurvePublicKey) -> bytes:
    """``Z``: 32-byte X coordinate of the shared point (§8.2)."""
    return private_key.exchange(ec.ECDH(), peer_public)


def hkdf_sha256(ikm: bytes, salt: bytes, info: bytes, length: int) -> bytes:
    return HKDF(algorithm=hashes.SHA256(), length=length, salt=salt, info=info).derive(ikm)


INFO_A2T = b"BLEBK1 a2t"
INFO_T2A = b"BLEBK1 t2a"


def session_keys(z: bytes, th: bytes) -> tuple[bytes, bytes]:
    """``(kA2T, kT2A)``; ``th`` is the raw 32-byte SHA-256 of the HS string (§8.2)."""
    return hkdf_sha256(z, th, INFO_A2T, 16), hkdf_sha256(z, th, INFO_T2A, 16)


def gcm_nonce(counter: int) -> bytes:
    """``0x00000000 || counter (uint64, big endian)`` (§8.3)."""
    if not 0 <= counter < 2**64:
        raise CryptoError("counter out of range")
    return b"\x00\x00\x00\x00" + counter.to_bytes(8, "big")


def gcm_encrypt(key: bytes, counter: int, plaintext: bytes) -> bytes:
    """Returns ``ciphertext || tag``; AAD is empty."""
    return AESGCM(key).encrypt(gcm_nonce(counter), plaintext, None)


def gcm_decrypt(key: bytes, counter: int, data: bytes) -> bytes:
    try:
        return AESGCM(key).decrypt(gcm_nonce(counter), data, None)
    except InvalidTag as exc:
        raise CryptoError("AES-GCM authentication failed") from exc


class Channel:
    """One direction pair of the secure channel with strict counters (§8.3).

    ``plaintext=True`` is Stage 1 / ``BLE_PLAINTEXT_DEV`` mode: messages pass
    unchanged. Never use it against a release build.
    """

    def __init__(self, send_key: bytes | None, recv_key: bytes | None, plaintext: bool = False):
        self.send_key = send_key
        self.recv_key = recv_key
        self.plaintext = plaintext
        self.send_counter = 0
        self.recv_counter = 0

    def seal(self, plaintext: bytes) -> bytes:
        if self.plaintext:
            return plaintext
        data = gcm_encrypt(self.send_key, self.send_counter, plaintext)
        self.send_counter += 1
        return data

    def open(self, data: bytes) -> bytes:
        if self.plaintext:
            return data
        # A failure leaves the counter unchanged; the caller must end the connection.
        plaintext = gcm_decrypt(self.recv_key, self.recv_counter, data)
        self.recv_counter += 1
        return plaintext

    def wipe(self) -> None:
        self.send_key = None
        self.recv_key = None
