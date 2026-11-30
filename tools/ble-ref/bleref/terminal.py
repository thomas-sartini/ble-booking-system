"""Reference terminal (§8, §9, §10) as a transport-independent state machine.

Used by the in-memory simulation and by ``fake-terminal``. It models the
protocol logic (state machine, ticket checks, op log, loans, AUTO_END, clock,
receipts, rate limit), not hardware. Storage is in memory; a failed atomic
write can be injected with ``fail_next_write``.

Implements contract v0.4 (idempotent retry of a known ``op`` in §9.3, clock
never moved backwards in §10.6, rate limit timing in §10.1).
"""

from __future__ import annotations

import os
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Callable

from cryptography.hazmat.primitives.asymmetric import ec

from . import PROTOCOL_VERSION
from .crypto import (
    Channel,
    CryptoError,
    ecdh,
    generate_private_key,
    load_public_key,
    public_b64u,
    session_keys,
    sign_raw,
    verify_raw,
)
from .encoding import (
    EncodingError,
    b64u_decode,
    b64u_encode,
    dkid as make_dkid,
    is_int,
    is_uuid_v4,
    json_bytes,
    parse_json_object,
)
from .protocol import (
    CLOCK_SKEW,
    TYP_TICKET,
    TYP_UPDATE,
    JwsError,
    jws_verify,
    make_receipt,
    proof_string,
    ticket_format_ok,
    transcript,
    update_format_ok,
)

CHALLENGE_TTL = 10
OVERDUE_GRACE = 900
QUEUE_LIMIT = 200
QUEUE_REFUSE_AT = 190
RATE_LIMIT_ERRORS = 5
RATE_LIMIT_WINDOW = 60
RATE_LIMIT_REFUSE = 60

RATE_COUNTED = {"TICKET_INVALID", "TICKET_NOT_YET_VALID", "TICKET_EXPIRED", "TICKET_USED", "PROOF_INVALID", "BAD_MESSAGE"}


class Rng:
    """Randomness source; replace for deterministic tests and vectors."""

    deterministic_signatures = False

    def ephemeral_key(self) -> ec.EllipticCurvePrivateKey:
        return generate_private_key()

    def nonce(self) -> bytes:
        return os.urandom(16)

    def challenge(self) -> bytes:
        return os.urandom(32)


class Clock:
    """Terminal clock: RTC (``rtc()``, epoch seconds) plus an offset set by updates (§10.6)."""

    def __init__(self, rtc: Callable[[], int] = lambda: int(time.time()), trusted: bool = True):
        self.rtc = rtc
        self.offset = 0
        self.trusted = trusted

    def now(self) -> int:
        return int(self.rtc()) + self.offset

    def set(self, t: int) -> None:
        self.offset = t - int(self.rtc())


@dataclass
class Terminal:
    tid: int
    rid: int
    identity_key: ec.EllipticCurvePrivateKey
    backend_keys: dict  # kid -> EllipticCurvePublicKey
    clock: Clock = field(default_factory=Clock)
    mono: Callable[[], float] = time.monotonic
    rng: Rng = field(default_factory=Rng)

    # persistent state (§10.5)
    loan: dict | None = None
    events: list = field(default_factory=list)  # all receipts, en ascending
    oplog: dict = field(default_factory=dict)  # op -> {bid, act, dkid, dpk, receipt, related}
    used_jti: dict = field(default_factory=dict)  # jti -> exp
    checked_in_bids: set = field(default_factory=set)
    ack: int = 0
    last_update_iat: int = 0
    door_closed: bool = True
    latch: str = "locked"
    fail_next_write: bool = False

    # volatile
    _failures: deque = field(default_factory=deque)
    _refuse_until: float = 0.0
    _busy: bool = False
    feedback: list = field(default_factory=list)  # hardware feedback log for tests

    @property
    def public_key_b64u(self) -> str:
        return public_b64u(self.identity_key)

    @property
    def last_event(self) -> int:
        return self.events[-1]["en"] if self.events else 0

    def unacked(self) -> list:
        return [r for r in self.events if r["en"] > self.ack]

    def connect(self, plaintext: bool = False) -> "TerminalSession":
        return TerminalSession(self, plaintext=plaintext)

    # ------------------------------------------------------------ rate limit (§10.1)

    def note_error(self, code: str) -> None:
        if code not in RATE_COUNTED:
            return
        now = self.mono()
        self._failures.append(now)
        while self._failures and now - self._failures[0] > RATE_LIMIT_WINDOW:
            self._failures.popleft()
        if len(self._failures) >= RATE_LIMIT_ERRORS:
            self._refuse_until = now + RATE_LIMIT_REFUSE
            self._failures.clear()

    def rate_limited(self) -> bool:
        return self.mono() < self._refuse_until

    # ------------------------------------------------------------ clock and updates (§10.6)

    def apply_update(self, token) -> bool:
        """Apply a terminal update; invalid or old updates are ignored silently."""
        if not isinstance(token, str):
            return False
        try:
            _, c = jws_verify(token, TYP_UPDATE, self.backend_keys)
        except JwsError:
            return False
        if not update_format_ok(c) or c["tid"] != self.tid or c["iat"] < self.last_update_iat:
            return False
        iat = c["iat"]
        self.ack = max(self.ack, c["ack"])
        if not self.clock.trusted:
            self.clock.set(iat)
            self.clock.trusted = True
        elif iat > self.clock.now():
            self.clock.set(iat)  # forward only; a TRUSTED clock never goes back (§10.6)
        self.last_update_iat = iat
        return True

    def is_overdue(self, loan: dict) -> bool:
        return self.clock.trusted and self.clock.now() > loan["bend"] + OVERDUE_GRACE

    # ------------------------------------------------------------ ticket (§10.2)

    def verify_ticket(self, token, retry: bool = False) -> tuple[str | None, dict | None]:
        """§10.2 in order. ``retry=True`` (known ``op``, §9.3) runs only steps 1-3 and 6."""
        try:
            _, c = jws_verify(token, TYP_TICKET, self.backend_keys)
        except JwsError:
            return "TICKET_INVALID", None
        if not ticket_format_ok(c):
            return "TICKET_INVALID", None
        if c["act"] != "CHECK_IN":
            return "TICKET_INVALID", None
        if c["tid"] != self.tid or c["rid"] != self.rid:
            return "WRONG_TERMINAL", None
        if not retry:
            if not self.clock.trusted:
                return "TIME_UNTRUSTED", None
            now = self.clock.now()
            if not c["nbf"] - CLOCK_SKEW <= now:
                return "TICKET_NOT_YET_VALID", None
            if not now <= c["exp"] + CLOCK_SKEW:
                return "TICKET_EXPIRED", None
        try:
            dpk = b64u_decode(c["dpk"], 65)
            load_public_key(dpk)
        except (EncodingError, CryptoError):
            return "TICKET_INVALID", None
        return None, c

    # ------------------------------------------------------------ receipts

    def _receipt(self, en: int, op, act: str, bid: int, dkid: str, jti, ts: int) -> dict:
        return make_receipt(
            self.identity_key,
            tid=self.tid,
            rid=self.rid,
            en=en,
            op=op,
            act=act,
            bid=bid,
            dkid=dkid,
            jti=jti,
            ts=ts,
            tq="T" if self.clock.trusted else "U",
            deterministic=self.rng.deterministic_signatures,
        )


class SessionClosed(Exception):
    pass


class TerminalSession:
    """One BLE connection. ``handle(message)`` returns the messages to send back."""

    def __init__(self, terminal: Terminal, plaintext: bool = False):
        self.t = terminal
        self.plaintext = plaintext
        self.state = "AWAIT_HELLO"
        self.channel: Channel | None = None
        self.th_b64u: str | None = None
        self.synced = False
        self.pending: dict | None = None
        self.challenge: str | None = None
        self.challenge_at = 0.0
        self.disconnect_reason: str | None = None
        self._rate_limited = False

    @property
    def closed(self) -> bool:
        return self.state in ("CLOSING", "DISCONNECTED")

    # ------------------------------------------------------------ output helpers

    def _send(self, obj: dict) -> bytes:
        return self.channel.seal(json_bytes(obj))

    def _error(self, code: str) -> list[bytes]:
        """Send ERROR, then CLOSING (terminal disconnects after 2 s). Session keys are dropped."""
        self.t.note_error(code)
        self.t.feedback.append(("rejected", code))
        data = self._send({"t": "ERROR", "code": code})
        self.state = "CLOSING"
        self.channel = None
        self.pending = None
        self.challenge = None
        return [data]

    def _disconnect(self, reason: str) -> list[bytes]:
        self.state = "DISCONNECTED"
        self.disconnect_reason = reason
        self.channel = None
        self.pending = None
        self.challenge = None
        return []

    # ------------------------------------------------------------ entry point

    def handle(self, message: bytes) -> list[bytes]:
        if self.closed or self.state == "PROCESSING":
            return []  # ignored (§10.1)
        if self.state == "AWAIT_HELLO":
            return self._on_hello(message)
        try:
            plaintext = self.channel.open(message)
        except CryptoError:
            return self._disconnect("decryption failure")
        if self._rate_limited:
            # §10.1: the first message after HELLO_ACK is answered with RATE_LIMITED.
            return self._error("RATE_LIMITED")
        try:
            msg = parse_json_object(plaintext)
        except EncodingError:
            return self._error("BAD_MESSAGE")
        if self.state == "READY":
            if msg.get("t") == "SYNC" and not self.synced:
                return self._on_sync(msg)
            if msg.get("t") == "AUTH_REQ":
                return self._on_auth_req(msg)
            return self._error("BAD_MESSAGE")
        if self.state == "AWAIT_PROOF":
            if msg.get("t") != "PROOF":
                return self._error("BAD_MESSAGE")
            return self._on_proof(msg)
        return self._error("BAD_MESSAGE")

    def check_timeouts(self) -> list[bytes]:
        """Call periodically. Only the challenge timeout produces an answer (§10.1)."""
        if self.state == "AWAIT_PROOF" and self.t.mono() - self.challenge_at > CHALLENGE_TTL:
            return self._error("CHALLENGE_EXPIRED")
        return []

    # ------------------------------------------------------------ handshake (§8.1)

    def _on_hello(self, message: bytes) -> list[bytes]:
        try:
            msg = parse_json_object(message)
        except EncodingError:
            return self._plain_error("BAD_MESSAGE")
        if msg.get("t") != "HELLO" or not is_int(msg.get("v")):
            return self._plain_error("BAD_MESSAGE")
        if msg["v"] != PROTOCOL_VERSION:
            return self._plain_error("UNSUPPORTED_VERSION")
        try:
            app_epk_raw = b64u_decode(msg.get("epk"), 65)
            app_epk = load_public_key(app_epk_raw)
            b64u_decode(msg.get("n"), 16)
        except (EncodingError, CryptoError):
            return self._plain_error("BAD_MESSAGE")

        eph = self.t.rng.ephemeral_key()
        term_epk = public_b64u(eph)
        term_nonce = b64u_encode(self.t.rng.nonce())
        tr = transcript(msg["epk"], term_epk, msg["n"], term_nonce, self.t.tid, self.t.rid)
        sig = sign_raw(self.t.identity_key, tr.hs, deterministic=self.t.rng.deterministic_signatures)
        z = ecdh(eph, app_epk)
        k_a2t, k_t2a = session_keys(z, tr.th)
        del eph, z
        self.channel = Channel(send_key=k_t2a, recv_key=k_a2t, plaintext=self.plaintext)
        self.th_b64u = tr.th_b64u
        self.state = "READY"
        self._rate_limited = self.t.rate_limited()
        ack = {
            "t": "HELLO_ACK",
            "v": PROTOCOL_VERSION,
            "tid": self.t.tid,
            "rid": self.t.rid,
            "epk": term_epk,
            "n": term_nonce,
            "sig": b64u_encode(sig),
        }
        return [json_bytes(ack)]

    def _plain_error(self, code: str) -> list[bytes]:
        self.t.note_error(code)
        self.state = "CLOSING"
        return [json_bytes({"t": "ERROR", "code": code})]

    # ------------------------------------------------------------ SYNC (§9.2)

    def _on_sync(self, msg: dict) -> list[bytes]:
        self.synced = True
        if "update" in msg:
            self.t.apply_update(msg["update"])  # invalid → ignored silently
        out = {
            "t": "SYNC_RESULT",
            "clock": "TRUSTED" if self.t.clock.trusted else "UNTRUSTED",
            "lastEvent": self.t.last_event,
            "ack": self.t.ack,
            "receipts": self.t.unacked()[:3],
        }
        return [self._send(out)]

    # ------------------------------------------------------------ AUTH_REQ (§9.3)

    def _on_auth_req(self, msg: dict) -> list[bytes]:
        op, act = msg.get("op"), msg.get("act")
        if not is_uuid_v4(op) or act not in ("CHECK_IN", "CHECK_OUT", "QUERY"):
            return self._error("BAD_MESSAGE")
        t = self.t
        if t._busy:
            return self._error("BUSY")

        saved = t.oplog.get(op) if act != "QUERY" else None
        if act == "CHECK_IN" and not isinstance(msg.get("ticket"), str):
            return self._error("BAD_MESSAGE")
        if act == "CHECK_OUT" and not is_int(msg.get("bid")):
            return self._error("BAD_MESSAGE")

        if saved is not None:
            # §9.3 retry of a known operation: no new-op checks; compare, then CHALLENGE.
            if act == "CHECK_IN":
                code, c = t.verify_ticket(msg["ticket"], retry=True)  # §10.2 steps 1-3, 6
                if code:
                    return self._error(code)
                request = (act, c["bid"], make_dkid(b64u_decode(c["dpk"], 65)))
                jti = c["jti"]
            else:
                request = (act, msg["bid"], saved["dkid"])
                jti = None
            if request != (saved["act"], saved["bid"], saved["dkid"]):
                return self._error("OP_CONFLICT")
            self.pending = {"op": op, "act": act, "bid": saved["bid"], "dpk": saved["dpk"], "dkid": saved["dkid"], "jti": jti}
        elif act == "CHECK_IN":
            code, c = t.verify_ticket(msg["ticket"])  # §10.2 steps 1-6, includes the clock
            if code:
                return self._error(code)
            dpk = c["dpk"]
            dk = make_dkid(b64u_decode(dpk, 65))
            if c["jti"] in t.used_jti:
                return self._error("TICKET_USED")
            code = self._checkin_loan_check(c["bid"])
            if code:
                return self._error(code)
            if len(t.unacked()) >= QUEUE_REFUSE_AT:
                return self._error("STORAGE_FULL")
            self.pending = {"op": op, "act": act, "bid": c["bid"], "dpk": dpk, "dkid": dk, "jti": c["jti"], "exp": c["exp"], "bend": c["bend"]}
        elif act == "CHECK_OUT":
            loan = t.loan
            if loan is None or loan["bid"] != msg["bid"]:
                return self._error("NO_ACTIVE_LOAN")
            self.pending = {"op": op, "act": act, "bid": loan["bid"], "dpk": loan["dpk"], "dkid": loan["dkid"], "jti": None}
        else:  # QUERY
            saved = t.oplog.get(op)
            if saved is None:
                return self._error("NOT_FOUND")
            self.pending = {"op": op, "act": "QUERY", "bid": saved["bid"], "dpk": saved["dpk"], "dkid": saved["dkid"], "jti": None}

        self.challenge = b64u_encode(t.rng.challenge())
        self.challenge_at = t.mono()
        self.state = "AWAIT_PROOF"
        return [self._send({"t": "CHALLENGE", "c": self.challenge})]

    def _checkin_loan_check(self, bid: int) -> str | None:
        t = self.t
        if bid in t.checked_in_bids:
            return "ALREADY_STARTED"
        if t.loan is not None:
            if not t.is_overdue(t.loan):
                return "RESOURCE_IN_USE"
            if not t.door_closed:
                return "DOOR_OPEN"
        return None

    # ------------------------------------------------------------ PROOF (§9.4) and processing (§10.3)

    def _on_proof(self, msg: dict) -> list[bytes]:
        t, p = self.t, self.pending
        if t.mono() - self.challenge_at > CHALLENGE_TTL:
            return self._error("CHALLENGE_EXPIRED")
        if not isinstance(msg.get("op"), str) or not isinstance(msg.get("sig"), str) or msg["op"] != p["op"]:
            return self._error("BAD_MESSAGE")
        challenge, self.challenge = self.challenge, None  # single use
        s = proof_string(self.th_b64u, challenge, p["op"], p["act"], p["bid"], t.tid, t.rid, p["jti"])
        try:
            sig = b64u_decode(msg["sig"], 64)
        except EncodingError:
            return self._error("PROOF_INVALID")
        if not verify_raw(load_public_key(b64u_decode(p["dpk"], 65)), s, sig):
            return self._error("PROOF_INVALID")

        self.state = "PROCESSING"
        if p["act"] == "QUERY":
            saved = t.oplog[p["op"]]
            return self._result(saved["receipt"], saved.get("related"))
        t._busy = True
        try:
            return self._process(p)
        finally:
            t._busy = False

    def _process(self, p: dict) -> list[bytes]:
        t = self.t
        saved = t.oplog.get(p["op"])
        if saved is not None:
            if (saved["bid"], saved["act"], saved["dkid"]) == (p["bid"], p["act"], p["dkid"]):
                return self._result(saved["receipt"], saved.get("related"))
            return self._error("OP_CONFLICT")

        now = t.clock.now()
        related = None
        if p["act"] == "CHECK_IN":
            if p["jti"] in t.used_jti:
                return self._error("TICKET_USED")
            code = self._checkin_loan_check(p["bid"])
            if code:
                return self._error(code)
            en = t.last_event + 1
            new_events = []
            if t.loan is not None:  # overdue + door closed, checked above (§10.4)
                old = t.loan
                related = t._receipt(en, None, "AUTO_END", old["bid"], old["dkid"], None, now)
                new_events.append(related)
                en += 1
            receipt = t._receipt(en, p["op"], "CHECK_IN", p["bid"], p["dkid"], p["jti"], now)
            new_events.append(receipt)
            new_loan = {"bid": p["bid"], "dkid": p["dkid"], "dpk": p["dpk"], "op": p["op"], "start": now, "bend": p["bend"]}
        else:  # CHECK_OUT
            if t.loan is None or t.loan["bid"] != p["bid"] or t.loan["dpk"] != p["dpk"]:
                return self._error("NO_ACTIVE_LOAN")
            if not t.door_closed:
                return self._error("DOOR_OPEN")
            receipt = t._receipt(t.last_event + 1, p["op"], "CHECK_OUT", p["bid"], p["dkid"], None, now)
            new_events = [receipt]
            new_loan = None

        # One atomic write (§10.3 step 4).
        if t.fail_next_write:
            t.fail_next_write = False
            return self._error("STORAGE_ERROR")
        t.loan = new_loan
        t.events.extend(new_events)
        t.oplog[p["op"]] = {
            "bid": p["bid"],
            "act": p["act"],
            "dkid": p["dkid"],
            "dpk": p["dpk"],
            "receipt": receipt,
            "related": [related] if related else None,
        }
        if p["act"] == "CHECK_IN":
            t.used_jti[p["jti"]] = p["exp"]
            t.checked_in_bids.add(p["bid"])
        # Only after the write: latch, feedback, RESULT (§10.3 step 5).
        t.latch = "released" if p["act"] == "CHECK_IN" else "locked"
        t.feedback.append(("success", p["act"]))
        return self._result(receipt, [related] if related else None)

    def _result(self, receipt: dict, related) -> list[bytes]:
        out = {"t": "RESULT", "receipt": receipt}
        if related:
            out["related"] = related
        data = self._send(out)
        self.state = "CLOSING"
        self.channel = None
        return [data]
