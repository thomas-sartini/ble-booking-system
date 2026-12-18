"""Terminal selection: candidates by RSSI, verified by the signed HELLO_ACK."""

import argparse
import asyncio
import re
import uuid
from pathlib import Path

import pytest

from bleref import testkeys as tk
from bleref.app import AppSession, ConnectionLost, HandshakeRejected, TerminalError
from bleref.ble_client import RX_UUID, SERVICE_UUID, TX_UUID
from bleref.cli import local_name_arg
from bleref.crypto import public_b64u
from bleref.discovery import Candidate, NoTerminalFound, order_by_rssi, run_on_verified_terminal
from bleref.memlink import MemoryLink
from tests.test_simulation import make_terminal, ticket

DISCOVERY_DOC = Path(__file__).resolve().parents[3] / "docs" / "specs" / "ble" / "advertising-and-discovery.md"


def _terminal(tid=tk.TID, rid=tk.RID, key="terminal"):
    term, _, _ = make_terminal()
    term.tid, term.rid, term.identity_key = tid, rid, tk.key(key)
    return term


def _run(candidates, action):
    links = {}

    async def open_transport(cand):
        if cand.handle is None:
            raise ConnectionLost("connect failed")
        links[cand.name] = MemoryLink(cand.handle.connect())
        return links[cand.name]

    def make_session(transport):
        return AppSession(transport, tid=tk.TID, rid=tk.RID, terminal_public_key=public_b64u(tk.key("terminal")), device_key=tk.key("device"))

    rejected = []
    result = asyncio.run(run_on_verified_terminal(candidates, open_transport, make_session, action, lambda c, e: rejected.append((c.name, e))))
    return result, links, rejected


def _sent_by_app(link):
    return [m for d, m in link.wire if d == "a2t"]


def test_service_uuid_matches_discovery_doc():
    assert SERVICE_UUID == "fd698d10-c5c7-429b-9fb3-18a41dd73998"
    assert SERVICE_UUID in DISCOVERY_DOC.read_text()
    assert RX_UUID == "8b0ed43e-09c3-46a3-8bb1-9ffd97e2eab8" and TX_UUID == "d576b251-4d71-41a3-8270-a62cd9d79769"


def test_order_by_rssi():
    c = [Candidate("a", -80), Candidate("b", None), Candidate("c", -40), Candidate("d", -60)]
    assert [x.handle for x in order_by_rssi(c)] == ["c", "d", "a", "b"]


def test_skips_wrong_and_fake_terminals_strongest_first():
    real = _terminal()
    candidates = [
        Candidate(real, -70, "real"),
        Candidate(_terminal(tid=8, rid=4), -50, "other-terminal"),  # genuine terminal, other tid/rid
        Candidate(_terminal(key="other_terminal"), -40, "fake"),  # claims tid 7, wrong key
        Candidate(None, -45, "unreachable"),
    ]
    op = str(uuid.uuid4())
    result, links, rejected = _run(candidates, lambda s: s.check_in(op, ticket()))
    assert result.receipt["tid"] == tk.TID and real.loan is not None
    assert [name for name, _ in rejected] == ["fake", "unreachable", "other-terminal"]
    assert isinstance(rejected[0][1], HandshakeRejected) and isinstance(rejected[2][1], HandshakeRejected)
    # Rejected terminals got nothing but HELLO and were disconnected.
    for name in ("fake", "other-terminal"):
        assert len(_sent_by_app(links[name])) == 1 and links[name].app_closed


def test_no_candidate_verifies():
    candidates = [Candidate(_terminal(tid=8), -50, "a"), Candidate(_terminal(key="other_terminal"), -60, "b")]
    with pytest.raises(NoTerminalFound) as e:
        _run(candidates, lambda s: s.check_in(str(uuid.uuid4()), ticket()))
    assert len(e.value.rejected) == 2


def test_no_candidates():
    with pytest.raises(NoTerminalFound):
        _run([], lambda s: s.check_in(str(uuid.uuid4()), ticket()))


def test_unverified_plain_error_moves_to_next_candidate():
    """A device answering HELLO with ERROR is not verified; it cannot stop the search."""
    real = _terminal()
    noisy = _terminal()
    noisy.connect = lambda plaintext=False: _AlwaysError()
    result, _, rejected = _run([Candidate(noisy, -30, "noisy"), Candidate(real, -60, "real")], lambda s: s.check_in(str(uuid.uuid4()), ticket()))
    assert result.receipt["act"] == "CHECK_IN"
    assert rejected[0][1].code == "UNSUPPORTED_VERSION"


class _AlwaysError:
    closed = False

    def handle(self, message):
        self.closed = True
        return [b'{"t":"ERROR","code":"UNSUPPORTED_VERSION"}']


def test_error_after_verification_is_not_retried_elsewhere():
    real = _terminal()
    real.clock.trusted = False
    second = _terminal()
    with pytest.raises(TerminalError) as e:
        _run([Candidate(real, -40, "real"), Candidate(second, -60, "second")], lambda s: s.check_in(str(uuid.uuid4()), ticket()))
    assert e.value.code == "TIME_UNTRUSTED"


def test_local_name_rules():
    assert local_name_arg("Lending Station") == "Lending Station"
    for bad in ("", "x" * 21, "Schließfach", "a\nb"):
        with pytest.raises(argparse.ArgumentTypeError):
            local_name_arg(bad)


def test_no_tid_in_advertised_name_or_help():
    import subprocess
    import sys

    root = Path(__file__).resolve().parents[1]
    sources = [p.read_text() for p in (root / "bleref").glob("*.py")] + [(root / "README.md").read_text()]
    assert not any(re.search(r"BLEBK-(<tid>|\{|\d)", s) for s in sources)
    help_text = subprocess.run([sys.executable, "-m", "bleref", "checkin", "--help"], cwd=root, capture_output=True, text=True).stdout
    assert "BLEBK-" not in help_text and "HELLO_ACK" in help_text
