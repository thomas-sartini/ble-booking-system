"""Reference app side (§7.2 step 6 onwards, §8, §9, §11) over an abstract message transport."""

from __future__ import annotations

import json
import os
from dataclasses import dataclass
from typing import Protocol

from cryptography.hazmat.primitives.asymmetric import ec

from . import PROTOCOL_VERSION
from .crypto import (
    Channel,
    CryptoError,
    ecdh,
    generate_private_key,
    load_public_key_b64u,
    public_b64u,
    public_bytes,
    session_keys,
    sign_raw,
    verify_b64u,
)
from .encoding import EncodingError, b64u_decode, b64u_encode, dkid, json_bytes, parse_json_object
from .protocol import proof_string, transcript, verify_receipt

# §9.7: whether retrying the same request can succeed.
ERROR_FINAL = {
    "UNSUPPORTED_VERSION": True,
    "BAD_MESSAGE": True,
    "TICKET_INVALID": True,
    "TICKET_NOT_YET_VALID": True,
    "TICKET_EXPIRED": True,
    "WRONG_TERMINAL": True,
    "TICKET_USED": True,
    "CHALLENGE_EXPIRED": False,
    "PROOF_INVALID": True,
    "RESOURCE_IN_USE": True,
    "ALREADY_STARTED": True,
    "NO_ACTIVE_LOAN": True,
    "DOOR_OPEN": False,
    "TIME_UNTRUSTED": False,
    "OP_CONFLICT": True,
    "NOT_FOUND": True,
    "BUSY": False,
    "RATE_LIMITED": False,
    "STORAGE_FULL": False,
    "STORAGE_ERROR": False,
}


class Transport(Protocol):
    async def send(self, message: bytes) -> None: ...

    async def recv(self, timeout: float) -> bytes: ...

    async def close(self) -> None: ...


class ConnectionLost(Exception):
    """The terminal closed the connection, or nothing arrived in time."""


class TerminalError(Exception):
    def __init__(self, code: str):
        super().__init__(code)
        self.code = code
        self.final = ERROR_FINAL.get(code, True)


class VerificationError(Exception):
    """The app refuses to continue (fake terminal, bad receipt, protocol violation)."""


class HandshakeRejected(VerificationError):
    """The peer is not the expected terminal, or did not complete a valid handshake.

    Raised before the app has sent anything but ``HELLO``, so trying the next
    discovery candidate is safe (§7.2). ``code`` is set when an unverified
    peer answered ``HELLO`` with a plain ``ERROR``.
    """

    def __init__(self, message: str, code: str | None = None):
        super().__init__(message)
        self.code = code


class AppRng:
    deterministic_signatures = False

    def ephemeral_key(self) -> ec.EllipticCurvePrivateKey:
        return generate_private_key()

    def nonce(self) -> bytes:
        return os.urandom(16)


@dataclass
class Outcome:
    receipt: dict
    related: list | None
    sync_result: dict | None


def ticket_claims_unverified(ticket: str) -> dict:
    """The app only reads its ticket (it got it from the backend over HTTPS); the terminal verifies it."""
    return json.loads(b64u_decode(ticket.split(".")[1]))


class AppSession:
    def __init__(
        self,
        transport: Transport,
        *,
        tid: int,
        rid: int,
        terminal_public_key: str,
        device_key: ec.EllipticCurvePrivateKey,
        plaintext: bool = False,
        rng: AppRng | None = None,
        timeout: float = 10.0,
    ):
        self.transport = transport
        self.tid, self.rid = tid, rid
        self.terminal_key = load_public_key_b64u(terminal_public_key)
        self.device_key = device_key
        self.plaintext = plaintext
        self.rng = rng or AppRng()
        self.timeout = timeout
        self.channel: Channel | None = None
        self.th_b64u: str | None = None
        self.log: list[tuple[str, dict]] = []  # (direction, plaintext JSON) for debugging

    @property
    def dkid(self) -> str:
        return dkid(public_bytes(self.device_key))

    # ------------------------------------------------------------ low level

    async def _recv_plain(self) -> dict:
        data = await self.transport.recv(self.timeout)
        msg = parse_json_object(data)
        self.log.append(("<-", msg))
        return msg

    async def _send(self, obj: dict) -> None:
        self.log.append(("->", obj))
        await self.transport.send(self.channel.seal(json_bytes(obj)))

    async def _recv(self, expected: str) -> dict:
        data = await self.transport.recv(self.timeout)
        try:
            msg = parse_json_object(self.channel.open(data))
        except (CryptoError, EncodingError) as exc:
            # §8.3: decryption failure ends the connection without an answer.
            await self.transport.close()
            raise VerificationError(f"cannot decrypt/parse terminal message: {exc}") from exc
        self.log.append(("<-", msg))
        if msg.get("t") == "ERROR":
            raise TerminalError(str(msg.get("code")))
        if msg.get("t") != expected:
            await self.transport.close()
            raise VerificationError(f"expected {expected}, got {msg.get('t')}")
        return msg

    # ------------------------------------------------------------ handshake (§8.1, §8.2)

    async def handshake(self) -> None:
        eph = self.rng.ephemeral_key()
        hello = {"t": "HELLO", "v": PROTOCOL_VERSION, "epk": public_b64u(eph), "n": b64u_encode(self.rng.nonce())}
        self.log.append(("->", hello))
        try:
            await self.transport.send(json_bytes(hello))
            ack = await self._recv_plain()
            if ack.get("t") == "ERROR":
                # Not verified yet: the answer may come from any device.
                raise HandshakeRejected(f"unverified peer answered ERROR {ack.get('code')}", code=str(ack.get("code")))
            if ack.get("t") != "HELLO_ACK" or ack.get("v") != PROTOCOL_VERSION:
                raise HandshakeRejected("expected HELLO_ACK v1")
            if ack.get("tid") != self.tid or ack.get("rid") != self.rid:
                raise HandshakeRejected(f"terminal reports tid {ack.get('tid')}/rid {ack.get('rid')}, expected {self.tid}/{self.rid}")
            term_epk = load_public_key_b64u(ack.get("epk"))
            b64u_decode(ack.get("n"), 16)
            tr = transcript(hello["epk"], ack["epk"], hello["n"], ack["n"], self.tid, self.rid)
            if not verify_b64u(self.terminal_key, tr.hs, ack.get("sig")):
                raise HandshakeRejected("HELLO_ACK signature invalid: not the expected terminal")
        except HandshakeRejected:
            await self.transport.close()
            raise
        except (CryptoError, EncodingError, TypeError, ConnectionLost) as exc:
            await self.transport.close()
            raise HandshakeRejected(f"invalid or missing HELLO_ACK: {exc}") from exc
        z = ecdh(eph, term_epk)
        k_a2t, k_t2a = session_keys(z, tr.th)
        del eph, z
        self.channel = Channel(send_key=k_a2t, recv_key=k_t2a, plaintext=self.plaintext)
        self.th_b64u = tr.th_b64u

    # ------------------------------------------------------------ SYNC (§9.2)

    async def sync(self, update: str | None = None) -> dict:
        msg = {"t": "SYNC"}
        if update:
            msg["update"] = update
        await self._send(msg)
        result = await self._recv("SYNC_RESULT")
        for r in result.get("receipts", []):
            if not verify_receipt(r, self.terminal_key):
                raise VerificationError("carried receipt has an invalid signature")
        return result

    # ------------------------------------------------------------ AUTH_REQ → CHALLENGE → PROOF → RESULT

    async def _authenticate(self, auth: dict, proof_act: str, bid: int, jti: str | None, expect_act: str) -> tuple[dict, list | None]:
        await self._send(auth)
        ch = await self._recv("CHALLENGE")
        c = ch.get("c")
        try:
            b64u_decode(c, 32)
        except EncodingError as exc:
            raise VerificationError("bad challenge") from exc
        s = proof_string(self.th_b64u, c, auth["op"], proof_act, bid, self.tid, self.rid, jti)
        sig = sign_raw(self.device_key, s, deterministic=self.rng.deterministic_signatures)
        await self._send({"t": "PROOF", "op": auth["op"], "sig": b64u_encode(sig)})
        res = await self._recv("RESULT")
        receipt, related = res.get("receipt"), res.get("related")
        self._check_receipt(receipt, auth["op"], expect_act, bid)
        for r in related or []:
            if not verify_receipt(r, self.terminal_key):
                raise VerificationError("related receipt has an invalid signature")
        return receipt, related

    def _check_receipt(self, r, op: str, act: str, bid: int) -> None:
        """§9.6: signature, then op, act, bid, tid must match the request."""
        if not verify_receipt(r, self.terminal_key):
            raise VerificationError("receipt signature or format invalid")
        if (r["op"], r["act"], r["bid"], r["tid"], r["rid"]) != (op, act, bid, self.tid, self.rid):
            raise VerificationError("receipt does not match the request")

    async def check_in(self, op: str, ticket: str, update: str | None = None, sync: bool = True) -> Outcome:
        c = ticket_claims_unverified(ticket)
        await self.handshake()
        sr = await self.sync(update) if sync else None
        receipt, related = await self._authenticate(
            {"t": "AUTH_REQ", "op": op, "act": "CHECK_IN", "ticket": ticket}, "CHECK_IN", c["bid"], c["jti"], "CHECK_IN"
        )
        return Outcome(receipt, related, sr)

    async def check_out(self, op: str, bid: int, update: str | None = None, sync: bool = True) -> Outcome:
        await self.handshake()
        sr = await self.sync(update) if sync else None
        receipt, related = await self._authenticate({"t": "AUTH_REQ", "op": op, "act": "CHECK_OUT", "bid": bid}, "CHECK_OUT", bid, None, "CHECK_OUT")
        return Outcome(receipt, related, sr)

    async def query(self, op: str, bid: int, original_act: str, update: str | None = None, sync: bool = True) -> Outcome:
        """§11.3: ask for the saved receipt of ``op`` (PROOF uses act=QUERY, jti='-')."""
        await self.handshake()
        sr = await self.sync(update) if sync else None
        receipt, related = await self._authenticate({"t": "AUTH_REQ", "op": op, "act": "QUERY"}, "QUERY", bid, None, original_act)
        return Outcome(receipt, related, sr)
