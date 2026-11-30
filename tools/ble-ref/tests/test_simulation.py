"""In-memory simulation: app side and terminal side of the reference implementation
run a full check-in and check-out session over the real framing and encryption."""

import asyncio
import json
import uuid

import pytest

from bleref import testkeys as tk
from bleref.app import AppRng, AppSession, ConnectionLost, TerminalError, VerificationError
from bleref.crypto import public_b64u, public_bytes
from bleref.encoding import dkid
from bleref.memlink import MemoryLink
from bleref.protocol import TYP_UPDATE, jws_sign, ticket_claims, update_claims
from bleref.terminal import Clock, Rng, Terminal


class SimTime:
    def __init__(self, t):
        self.t = t

    def __call__(self):
        return self.t


class FixedTerminalRng(Rng):
    deterministic_signatures = True

    def __init__(self, challenges):
        self._challenges = list(challenges)

    def ephemeral_key(self):
        return tk.key("terminal_ephemeral")

    def nonce(self):
        return tk.TERMINAL_NONCE

    def challenge(self):
        return self._challenges.pop(0)


class FixedAppRng(AppRng):
    deterministic_signatures = True

    def ephemeral_key(self):
        return tk.key("app_ephemeral")

    def nonce(self):
        return tk.APP_NONCE


def run(coro):
    return asyncio.run(coro)


def make_terminal(now=tk.CHECKIN_TIME, rng=None):
    rtc, mono = SimTime(now), SimTime(1000.0)
    term = Terminal(
        tid=tk.TID,
        rid=tk.RID,
        identity_key=tk.key("terminal"),
        backend_keys={tk.TEST_KID: tk.key("backend").public_key()},
        clock=Clock(rtc=rtc),
        mono=mono,
        rng=rng or Rng(),
    )
    return term, rtc, mono


def ticket(bid=tk.BID, device="device", iat=tk.TICKET_IAT, bend=tk.BOOKING_END, jti=None, tid=tk.TID):
    c = ticket_claims(jti or str(uuid.uuid4()), bid, tk.RID, tid, public_b64u(tk.key(device)), bend, iat)
    return jws_sign(tk.key("backend"), tk.TEST_KID, "bk-ticket+jwt", c)


def update(iat, ack=0):
    return jws_sign(tk.key("backend"), tk.TEST_KID, TYP_UPDATE, update_claims(tk.TID, iat, ack))


def app(term, device="device", plaintext=False, rng=None, **link_kw):
    link = MemoryLink(term.connect(plaintext=plaintext), **link_kw)
    return AppSession(link, tid=tk.TID, rid=tk.RID, terminal_public_key=term.public_key_b64u, device_key=tk.key(device), plaintext=plaintext, rng=rng), link


# --------------------------------------------------------------------------- the main scenario


@pytest.mark.parametrize("plaintext", [False, True], ids=["encrypted", "stage1-plaintext"])
def test_full_checkin_checkout(plaintext):
    term, rtc, mono = make_terminal()
    s, _ = app(term, plaintext=plaintext)
    op_in = str(uuid.uuid4())
    res = run(s.check_in(op_in, ticket(), update=update(tk.CHECKIN_TIME - 10)))
    assert res.receipt["act"] == "CHECK_IN" and res.receipt["en"] == 1 and res.receipt["tq"] == "T"
    assert res.receipt["dkid"] == dkid(public_bytes(tk.key("device")))
    assert res.sync_result == {"t": "SYNC_RESULT", "clock": "TRUSTED", "lastEvent": 0, "ack": 0, "receipts": []}
    assert term.loan["bid"] == tk.BID and term.latch == "released"

    rtc.t = tk.CHECKOUT_TIME
    s, _ = app(term, plaintext=plaintext)
    op_out = str(uuid.uuid4())
    res = run(s.check_out(op_out, tk.BID))
    assert res.receipt["act"] == "CHECK_OUT" and res.receipt["en"] == 2 and res.receipt["jti"] == "-"
    assert term.loan is None and term.latch == "locked"
    # The unacknowledged receipts travel with the next SYNC (courier principle).
    assert [r["en"] for r in res.sync_result["receipts"]] == [1]

    # Backend acknowledges both; the queue empties.
    s, _ = app(term, plaintext=plaintext)
    run(s.handshake())
    sr = run(s.sync(update(tk.CHECKOUT_TIME, ack=2)))
    assert sr["ack"] == 2 and sr["receipts"] == [] and sr["lastEvent"] == 2


def test_session_reproduces_vector_frames(vectors):
    """With the test keys and nonces the simulation sends exactly the bytes of the vector file."""
    term, rtc, _ = make_terminal(rng=FixedTerminalRng([tk.CHALLENGE]))
    s, link = app(term, rng=FixedAppRng())
    t = vectors["ticket"]["jws"]
    res = run(s.check_in(tk.OP_CHECKIN, t, update=vectors["update"]["jws"]))
    assert res.receipt == vectors["receipt"]["json"]

    h = vectors["handshake"]
    a2t = [m for d, m in link.wire if d == "a2t"]
    t2a = [m for d, m in link.wire if d == "t2a"]
    assert a2t[0].decode() == h["hello"]
    assert t2a[0].decode() == h["hello_ack"]
    assert [m.hex() for m in a2t[1:]] == [f["ciphertext_tag_hex"] for f in vectors["frames"]["app_to_terminal"]["messages"]]
    assert [m.hex() for m in t2a[1:]] == [f["ciphertext_tag_hex"] for f in vectors["frames"]["terminal_to_app"]["messages"]]


def test_small_mtu_chunking():
    term, _, _ = make_terminal()
    s, _ = app(term, chunk_size=20)
    res = run(s.check_in(str(uuid.uuid4()), ticket()))
    assert res.receipt["en"] == 1


# --------------------------------------------------------------------------- unknown result + QUERY (§11.3)


def test_lost_result_then_query():
    term, _, _ = make_terminal()
    op = str(uuid.uuid4())
    dropped = []

    def drop_result(msg):
        # Drop the 4th terminal message (HELLO_ACK, SYNC_RESULT, CHALLENGE, RESULT).
        dropped.append(msg)
        return None if len(dropped) == 4 else msg

    s, _ = app(term, t2a_hook=drop_result)
    with pytest.raises(ConnectionLost):
        run(s.check_in(op, ticket()))
    assert term.loan is not None  # it did happen

    s, _ = app(term)
    res = run(s.query(op, tk.BID, "CHECK_IN"))
    assert res.receipt == term.oplog[op]["receipt"]
    assert term.last_event == 1  # no second event


def test_query_unknown_op_not_found():
    term, _, _ = make_terminal()
    s, _ = app(term)
    with pytest.raises(TerminalError) as e:
        run(s.query(str(uuid.uuid4()), tk.BID, "CHECK_IN"))
    assert e.value.code == "NOT_FOUND" and e.value.final


def test_storage_error_then_query_not_found():
    term, _, _ = make_terminal()
    term.fail_next_write = True
    op = str(uuid.uuid4())
    s, _ = app(term)
    with pytest.raises(TerminalError) as e:
        run(s.check_in(op, ticket()))
    assert e.value.code == "STORAGE_ERROR" and not e.value.final
    assert term.loan is None and term.latch == "locked"
    s, _ = app(term)
    with pytest.raises(TerminalError) as e:
        run(s.query(op, tk.BID, "CHECK_IN"))
    assert e.value.code == "NOT_FOUND"


# --------------------------------------------------------------------------- rejections


def _error_of(coro):
    with pytest.raises(TerminalError) as e:
        run(coro)
    return e.value.code


def test_ticket_reuse_rejected():
    term, _, _ = make_terminal()
    t = ticket()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), t))
    s, _ = app(term)
    assert _error_of(s.check_in(str(uuid.uuid4()), t)) == "TICKET_USED"


def test_wrong_device_proof():
    """Ticket for device A, proof by device B (copied ticket)."""
    term, _, _ = make_terminal()
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_in(str(uuid.uuid4()), ticket(device="device"))) == "PROOF_INVALID"
    assert term.loan is None


def test_checkout_by_other_device_rejected():
    term, _, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_out(str(uuid.uuid4()), tk.BID)) == "PROOF_INVALID"
    assert term.loan is not None


def test_resource_in_use_and_already_started():
    term, _, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_in(str(uuid.uuid4()), ticket(bid=999, device="other_device"))) == "RESOURCE_IN_USE"
    s, _ = app(term)
    assert _error_of(s.check_in(str(uuid.uuid4()), ticket())) == "ALREADY_STARTED"


def test_checkout_door_open_then_retry_same_op():
    term, rtc, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    term.door_closed = False
    op = str(uuid.uuid4())
    s, _ = app(term)
    code = _error_of(s.check_out(op, tk.BID))
    assert code == "DOOR_OPEN"
    term.door_closed = True
    s, _ = app(term)
    assert run(s.check_out(op, tk.BID)).receipt["act"] == "CHECK_OUT"


def test_no_active_loan():
    term, _, _ = make_terminal()
    s, _ = app(term)
    assert _error_of(s.check_out(str(uuid.uuid4()), tk.BID)) == "NO_ACTIVE_LOAN"


def test_overdue_loan_auto_end():
    term, rtc, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    # Next booking, after end + 15 min grace.
    rtc.t = tk.BOOKING_END + 901
    s, _ = app(term, device="other_device")
    res = run(s.check_in(str(uuid.uuid4()), ticket(bid=1235, device="other_device", iat=rtc.t - 60, bend=rtc.t + 3600)))
    assert [r["act"] for r in res.related] == ["AUTO_END"]
    auto = res.related[0]
    assert auto["en"] == 2 and auto["op"] == "-" and auto["jti"] == "-" and auto["bid"] == tk.BID
    assert res.receipt["en"] == 3 and term.loan["bid"] == 1235


def test_untrusted_clock():
    term, _, _ = make_terminal()
    term.clock.trusted = False
    s, _ = app(term)
    assert _error_of(s.check_in(str(uuid.uuid4()), ticket())) == "TIME_UNTRUSTED"
    # A fresh update makes it TRUSTED again (§10.6).
    s, _ = app(term)
    s_res = run(s.check_in(str(uuid.uuid4()), ticket(), update=update(tk.CHECKIN_TIME)))
    assert s_res.sync_result["clock"] == "TRUSTED"


def test_checkout_untrusted_clock_has_tq_u():
    term, _, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    term.clock.trusted = False
    s, _ = app(term)
    assert run(s.check_out(str(uuid.uuid4()), tk.BID)).receipt["tq"] == "U"


def test_challenge_expired():
    term, _, mono = make_terminal()
    s, link = app(term)

    sent = []

    def slow(msg):
        sent.append(msg)
        if len(sent) == 4:  # HELLO, SYNC, AUTH_REQ, PROOF: the PROOF arrives 11 s late
            mono.t += 11
        return msg

    link.a2t_hook = slow
    assert _error_of(s.check_in(str(uuid.uuid4()), ticket())) == "CHALLENGE_EXPIRED"


def test_fake_terminal_detected():
    """A terminal with another identity key cannot complete the handshake."""
    term, _, _ = make_terminal()
    term.identity_key = tk.key("other_terminal")
    link = MemoryLink(term.connect())
    s = AppSession(link, tid=tk.TID, rid=tk.RID, terminal_public_key=public_b64u(tk.key("terminal")), device_key=tk.key("device"))
    with pytest.raises(VerificationError):
        run(s.check_in(str(uuid.uuid4()), ticket()))
    assert link.app_closed


def test_tampered_frame_disconnects_silently():
    term, _, _ = make_terminal()
    count = []

    def flip(msg):
        count.append(1)
        if len(count) == 2:  # first encrypted message (SYNC)
            msg = msg[:-1] + bytes([msg[-1] ^ 1])
        return msg

    s, link = app(term, a2t_hook=flip)
    with pytest.raises(ConnectionLost):
        run(s.check_in(str(uuid.uuid4()), ticket()))
    assert link.session.state == "DISCONNECTED"


def test_unsupported_version():
    term, _, _ = make_terminal()
    sess = term.connect()
    out = sess.handle(b'{"t":"HELLO","v":2,"epk":"x","n":"y"}')
    assert json.loads(out[0]) == {"t": "ERROR", "code": "UNSUPPORTED_VERSION"}


def test_op_conflict():
    term, rtc, _ = make_terminal()
    op = str(uuid.uuid4())
    s, _ = app(term)
    run(s.check_in(op, ticket()))
    rtc.t = tk.BOOKING_END + 901
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_in(op, ticket(bid=1235, device="other_device", iat=rtc.t, bend=rtc.t + 3600))) == "OP_CONFLICT"


def test_rate_limit():
    term, _, mono = make_terminal()
    for _ in range(5):
        s, _ = app(term)
        _error_of(s.check_in(str(uuid.uuid4()), ticket(tid=8)))  # WRONG_TERMINAL does not count
    s, _ = app(term)
    assert run(s.check_in(str(uuid.uuid4()), ticket())).receipt["en"] == 1  # not rate limited
    bad = ticket()[:-4] + "AAAA"
    for _ in range(5):
        s, _ = app(term)
        assert _error_of(s.check_in(str(uuid.uuid4()), bad)) == "TICKET_INVALID"
    s, _ = app(term)
    assert _error_of(s.check_out(str(uuid.uuid4()), tk.BID)) == "RATE_LIMITED"
    mono.t += 61
    s, _ = app(term)
    assert run(s.check_out(str(uuid.uuid4()), tk.BID)).receipt["act"] == "CHECK_OUT"


def test_storage_full():
    term, _, _ = make_terminal()
    term.events = [{"en": i} for i in range(1, 191)]
    s, _ = app(term)
    assert _error_of(s.check_in(str(uuid.uuid4()), ticket(), sync=False)) == "STORAGE_FULL"


# --------------------------------------------------------------------------- v0.4: retry of a known op (§9.3)


def _drop_nth_t2a(n):
    """Hook that drops the n-th terminal message (1 = HELLO_ACK)."""
    seen = []

    def hook(msg):
        seen.append(msg)
        return None if len(seen) == n else msg

    return hook


def _lost_checkin(term, op, t):
    s, _ = app(term, t2a_hook=_drop_nth_t2a(4))  # HELLO_ACK, SYNC_RESULT, CHALLENGE, [RESULT]
    with pytest.raises(ConnectionLost):
        run(s.check_in(op, t))
    assert term.oplog[op]["receipt"]["en"] == 1


def test_retry_lost_result_with_expired_ticket():
    term, rtc, _ = make_terminal()
    op, t = str(uuid.uuid4()), ticket()
    _lost_checkin(term, op, t)
    rtc.t = tk.TICKET_IAT + 1800 + 31  # now > exp + 30: the old ticket has expired (and is used)
    s, _ = app(term)
    res = run(s.check_in(op, t))
    assert res.receipt == term.oplog[op]["receipt"]
    assert term.last_event == 1 and len(term.events) == 1  # no second event


def test_retry_lost_result_with_new_ticket():
    term, _, _ = make_terminal()
    op = str(uuid.uuid4())
    _lost_checkin(term, op, ticket())
    s, _ = app(term)
    assert run(s.check_in(op, ticket())).receipt == term.oplog[op]["receipt"]  # not TICKET_USED / ALREADY_STARTED
    assert term.last_event == 1


def test_retry_with_untrusted_clock_returns_saved_receipt():
    term, _, _ = make_terminal()
    op, t = str(uuid.uuid4()), ticket()
    _lost_checkin(term, op, t)
    term.clock.trusted = False
    s, _ = app(term)
    assert run(s.check_in(op, t)).receipt["en"] == 1


def test_retry_lost_checkout_result():
    term, _, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    op = str(uuid.uuid4())
    s, _ = app(term, t2a_hook=_drop_nth_t2a(4))
    with pytest.raises(ConnectionLost):
        run(s.check_out(op, tk.BID))
    assert term.loan is None
    s, _ = app(term)
    res = run(s.check_out(op, tk.BID))  # not NO_ACTIVE_LOAN
    assert res.receipt == term.oplog[op]["receipt"] and term.last_event == 2


def test_retry_after_door_open_on_checkin_with_auto_end():
    term, rtc, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    rtc.t = tk.BOOKING_END + 901
    term.door_closed = False
    op = str(uuid.uuid4())
    t = ticket(bid=1235, device="other_device", iat=rtc.t - 60, bend=rtc.t + 3600)
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_in(op, t)) == "DOOR_OPEN"
    term.door_closed = True
    s, _ = app(term, device="other_device")
    res = run(s.check_in(op, t))
    assert res.receipt["bid"] == 1235 and [r["act"] for r in res.related] == ["AUTO_END"]


def test_retry_after_lost_result_returns_related_again():
    term, rtc, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    rtc.t = tk.BOOKING_END + 901
    op = str(uuid.uuid4())
    t = ticket(bid=1235, device="other_device", iat=rtc.t - 60, bend=rtc.t + 3600)
    s, _ = app(term, device="other_device", t2a_hook=_drop_nth_t2a(4))
    with pytest.raises(ConnectionLost):
        run(s.check_in(op, t))
    s, _ = app(term, device="other_device")
    res = run(s.check_in(op, t))
    assert res.related == term.oplog[op]["related"] and term.last_event == 3


def test_retry_op_conflict_other_bid():
    term, _, _ = make_terminal()
    op = str(uuid.uuid4())
    _lost_checkin(term, op, ticket())
    s, _ = app(term)
    assert _error_of(s.check_in(op, ticket(bid=999))) == "OP_CONFLICT"


def test_retry_op_conflict_other_device():
    term, _, _ = make_terminal()
    op = str(uuid.uuid4())
    _lost_checkin(term, op, ticket())
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_in(op, ticket(device="other_device"))) == "OP_CONFLICT"


def test_retry_op_conflict_other_act():
    term, _, _ = make_terminal()
    op = str(uuid.uuid4())
    _lost_checkin(term, op, ticket())
    s, _ = app(term)
    assert _error_of(s.check_out(op, tk.BID)) == "OP_CONFLICT"
    assert term.loan is not None


def test_retry_op_conflict_checkout_other_bid():
    term, _, _ = make_terminal()
    s, _ = app(term)
    run(s.check_in(str(uuid.uuid4()), ticket()))
    op = str(uuid.uuid4())
    s, _ = app(term)
    run(s.check_out(op, tk.BID))
    s, _ = app(term)
    assert _error_of(s.check_out(op, 999)) == "OP_CONFLICT"


def test_retry_still_checks_ticket_signature_and_terminal():
    term, _, _ = make_terminal()
    op, t = str(uuid.uuid4()), ticket()
    _lost_checkin(term, op, t)
    s, _ = app(term)
    assert _error_of(s.check_in(op, t[:-4] + "AAAA")) == "TICKET_INVALID"
    s, _ = app(term)
    assert _error_of(s.check_in(op, ticket(tid=8))) == "WRONG_TERMINAL"


def test_retry_proof_must_come_from_saved_device_key():
    """Copied ticket + known op: the PROOF is checked against the saved device key."""
    term, _, _ = make_terminal()
    op, t = str(uuid.uuid4()), ticket()
    _lost_checkin(term, op, t)
    s, _ = app(term, device="other_device")
    assert _error_of(s.check_in(op, t)) == "PROOF_INVALID"


# --------------------------------------------------------------------------- v0.4: clock (§10.6)


def test_trusted_clock_never_moves_back():
    term, rtc, _ = make_terminal()
    before = term.clock.now()
    assert term.apply_update(update(before - 3600))
    assert term.clock.now() == before
    assert term.apply_update(update(before - 3600))  # same iat again: accepted, still no change
    assert term.clock.now() == before


def test_trusted_clock_moves_forward():
    term, _, _ = make_terminal()
    target = term.clock.now() + 500
    assert term.apply_update(update(target))
    assert term.clock.now() == target and term.clock.trusted


def test_untrusted_clock_set_to_update_even_backwards():
    term, _, _ = make_terminal()
    term.clock.trusted = False
    target = term.clock.now() - 3600
    assert term.apply_update(update(target, ack=0))
    assert term.clock.now() == target and term.clock.trusted


def test_older_update_ignored():
    term, _, _ = make_terminal()
    now = term.clock.now()
    assert term.apply_update(update(now, ack=3))
    assert not term.apply_update(update(now - 1, ack=9))
    assert term.ack == 3


# --------------------------------------------------------------------------- v0.4: PROOF op (§9.4), rate limit (§10.1)


def test_proof_with_other_op_is_bad_message():
    term, _, _ = make_terminal()
    s, _ = app(term)

    async def flow():
        await s.handshake()
        await s._send({"t": "AUTH_REQ", "op": str(uuid.uuid4()), "act": "CHECK_IN", "ticket": ticket()})
        await s._recv("CHALLENGE")
        await s._send({"t": "PROOF", "op": str(uuid.uuid4()), "sig": "A" * 86})
        await s._recv("RESULT")

    assert _error_of(flow()) == "BAD_MESSAGE"


def test_rate_limited_after_hello_ack_on_first_message():
    term, _, mono = make_terminal()
    term._refuse_until = mono.t + 60
    s, link = app(term)
    run(s.handshake())  # HELLO_ACK is still sent and verifies
    with pytest.raises(TerminalError) as e:
        run(s.sync())
    assert e.value.code == "RATE_LIMITED" and not e.value.final
    assert link.session.closed


def test_rate_limited_answers_even_malformed_first_message():
    term, _, mono = make_terminal()
    term._refuse_until = mono.t + 60
    s, _ = app(term)
    run(s.handshake())
    run(s.transport.send(s.channel.seal(b"not json")))
    with pytest.raises(TerminalError) as e:
        run(s._recv("SYNC_RESULT"))
    assert e.value.code == "RATE_LIMITED"
