"""TEST-ONLY keys, nonces and identifiers.

!!! These values are PUBLIC. They are derived from fixed labels so that the
!!! vector file is reproducible. Never provision them on a real terminal that
!!! guards anything, never configure them in a deployed backend.

Each private scalar is ``int(SHA-256("BLEBK1 TEST-ONLY <label>")) mod (n-1) + 1``.
"""

from __future__ import annotations

from functools import lru_cache

from .crypto import N, private_key_from_scalar
from .encoding import sha256

WARNING = "TEST-ONLY - public key material, never use in production"

TEST_KID = "tk-test"

# Scenario (example values). 1795698000 = 2026-11-26T13:00:00Z.
TID = 7
RID = 3
BID = 1234
DEVICE_ID = 12
BOOKING_START = 1795698000
BOOKING_END = BOOKING_START + 3600
TICKET_IAT = BOOKING_START - 300  # 5 min before start, inside the check-in window
CHECKIN_TIME = BOOKING_START + 60
CHECKOUT_TIME = BOOKING_START + 2400

TICKET_JTI = "9b1e6c2a-4f3d-4a8e-9c71-2d5b8e0f1a34"
OP_CHECKIN = "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f"
OP_CHECKOUT = "c2d4e6f8-1a3b-4d5e-9f70-8192a3b4c5d6"

KEY_LABELS = {
    "backend": "backend ticket key tk-test",
    "terminal": "terminal identity key tid 7",
    "device": "device key deviceId 12",
    "app_ephemeral": "app ephemeral key",
    "terminal_ephemeral": "terminal ephemeral key",
    # Extra keys for negative vectors only.
    "other_device": "other device key",
    "other_terminal": "other terminal identity key",
}


def _derived(label: str, size: int) -> bytes:
    return sha256(f"BLEBK1 TEST-ONLY {label}".encode("ascii"))[:size]


@lru_cache(maxsize=None)
def key(name: str):
    label = KEY_LABELS[name]
    scalar = int.from_bytes(_derived(label, 32), "big") % (N - 1) + 1
    return private_key_from_scalar(scalar)


APP_NONCE = _derived("app nonce", 16)
TERMINAL_NONCE = _derived("terminal nonce", 16)
CHALLENGE = _derived("challenge", 32)
CHECKOUT_CHALLENGE = _derived("checkout challenge", 32)
QUERY_CHALLENGE = _derived("query challenge", 32)
