"""Every negative vector is rejected by the reference implementation."""

import pytest

from bleref import testkeys as tk
from bleref.crypto import CryptoError, gcm_decrypt, load_public_key_b64u, verify_b64u
from bleref.encoding import EncodingError, b64u_decode
from bleref.framing import FramingError, Reassembler
from bleref.protocol import verify_receipt
from bleref.terminal import Clock, Terminal


def _terminal(vectors, now):
    k = vectors["keys"]
    return Terminal(
        tid=vectors["scenario"]["tid"],
        rid=vectors["scenario"]["rid"],
        identity_key=tk.key("terminal"),
        backend_keys={k["backend"]["kid"]: load_public_key_b64u(k["backend"]["public_b64u"])},
        clock=Clock(rtc=lambda: now, trusted=True),
    )


def _cases(kind):
    import json
    from tests.conftest import VECTOR_FILE

    data = json.loads(VECTOR_FILE.read_text())
    return [pytest.param(c, id=c["id"]) for c in data["negative"] if c["kind"] == kind]


def test_all_kinds_covered(vectors):
    kinds = {c["kind"] for c in vectors["negative"]}
    assert kinds == {"public_key", "b64u", "ticket", "update", "frame", "receipt", "handshake", "proof", "framing"}
    ids = [c["id"] for c in vectors["negative"]]
    assert len(ids) == len(set(ids))


@pytest.mark.parametrize("case", _cases("public_key"))
def test_public_key(case):
    with pytest.raises(CryptoError):
        load_public_key_b64u(case["public_b64u"])


@pytest.mark.parametrize("case", _cases("b64u"))
def test_b64u(case):
    with pytest.raises(EncodingError):
        b64u_decode(case["input"])


@pytest.mark.parametrize("case", _cases("ticket"))
def test_ticket(vectors, case):
    term = _terminal(vectors, case.get("now", vectors["ticket"]["now"]))
    code, claims = term.verify_ticket(case["jws"])
    assert code == case["expect"] and claims is None


def test_ticket_positive_and_boundaries(vectors):
    t = vectors["ticket"]
    assert _terminal(vectors, t["now"]).verify_ticket(t["jws"])[0] is None
    for check in t["time_checks"]:
        code, _ = _terminal(vectors, check["now"]).verify_ticket(t["jws"])
        assert (code or "valid") == check["expect"], check


@pytest.mark.parametrize("case", _cases("update"))
def test_update_ignored(vectors, case):
    term = _terminal(vectors, vectors["ticket"]["now"])
    assert term.apply_update(case["jws"]) is False
    assert term.ack == 0 and term.last_update_iat == 0


def test_update_positive(vectors):
    term = _terminal(vectors, vectors["ticket"]["now"])
    assert term.apply_update(vectors["update"]["jws"]) is True


@pytest.mark.parametrize("case", _cases("frame"))
def test_frame(case):
    with pytest.raises(CryptoError):
        gcm_decrypt(bytes.fromhex(case["key_hex"]), case["expected_counter"], bytes.fromhex(case["data_hex"]))


@pytest.mark.parametrize("case", _cases("receipt"))
def test_receipt(vectors, case):
    assert not verify_receipt(case["receipt"], load_public_key_b64u(vectors["keys"]["terminal"]["public_b64u"]))


@pytest.mark.parametrize("case", _cases("handshake"))
def test_handshake(vectors, case):
    assert not verify_b64u(load_public_key_b64u(vectors["keys"]["terminal"]["public_b64u"]), case["hs"].encode(), case["sig"])


@pytest.mark.parametrize("case", _cases("proof"))
def test_proof(vectors, case):
    assert not verify_b64u(load_public_key_b64u(vectors["keys"]["device"]["public_b64u"]), case["proof_string"].encode(), case["sig"])


@pytest.mark.parametrize("case", _cases("framing"))
def test_framing(case):
    r = Reassembler()
    with pytest.raises(FramingError):
        for c in case["chunks_hex"]:
            r.feed(bytes.fromhex(c))


def test_framing_length_reached_waits_for_last():
    """v0.4 §7.3: only a LAST chunk ends a message; data after the announced length is an error."""
    r = Reassembler()
    assert r.feed(bytes([0x01]) + b"\x00\x02{}") is None
    assert r.feed(bytes([0x02])) == b"{}"
    r = Reassembler()
    r.feed(bytes([0x01]) + b"\x00\x02{}")
    with pytest.raises(FramingError):
        r.feed(bytes([0x02]) + b"x")


def test_b64u_canonical_accepted():
    assert b64u_decode("QQ") == b"A"
    with pytest.raises(EncodingError):
        b64u_decode("QR")
