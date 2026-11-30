"""Discovery and terminal selection (§7.1, §7.2; docs/ble-advertising-and-discovery.md).

Advertising carries only the service UUID (and maybe a display name). It is
never trusted: two terminals cannot be told apart before connecting. The app
therefore tries candidates strongest RSSI first and keeps the first one whose
signed ``HELLO_ACK`` proves the expected ``tid``/``rid`` and terminal key.
Any other candidate is disconnected right after ``HELLO_ACK``, before anything
but ``HELLO`` was sent to it.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Awaitable, Callable

from .app import ConnectionLost, HandshakeRejected


@dataclass
class Candidate:
    handle: Any  # platform device handle; not a terminal ID, never stored as one
    rssi: int | None
    name: str | None = None  # display label only, never used for decisions


def order_by_rssi(candidates: list[Candidate]) -> list[Candidate]:
    """Strongest first; candidates without RSSI last. RSSI is only a hint."""
    return sorted(candidates, key=lambda c: (c.rssi is None, -(c.rssi or 0)))


class NoTerminalFound(ConnectionLost):
    def __init__(self, message: str, rejected: list[tuple[Candidate, Exception]]):
        super().__init__(message)
        self.rejected = rejected


async def run_on_verified_terminal(
    candidates: list[Candidate],
    open_transport: Callable[[Candidate], Awaitable[Any]],
    make_session: Callable[[Any], Any],
    action: Callable[[Any], Awaitable[Any]],
    on_reject: Callable[[Candidate, Exception], None] | None = None,
):
    """Try ``candidates`` in RSSI order until one passes the handshake, then run ``action``.

    ``action(session)`` must start with the handshake (all :class:`AppSession`
    flows do). Only :class:`HandshakeRejected` and connection failures before
    the handshake move on to the next candidate; any later error is final for
    this attempt and is raised unchanged (an unknown result must be resolved
    with ``query`` at the same terminal, §11.3).
    """
    rejected: list[tuple[Candidate, Exception]] = []
    for cand in order_by_rssi(candidates):
        try:
            transport = await open_transport(cand)
        except (ConnectionLost, OSError, TimeoutError) as exc:
            rejected.append((cand, exc))
            if on_reject:
                on_reject(cand, exc)
            continue
        try:
            return await action(make_session(transport))
        except HandshakeRejected as exc:
            rejected.append((cand, exc))
            if on_reject:
                on_reject(cand, exc)
        finally:
            await transport.close()
    if not candidates:
        raise NoTerminalFound("Locker not found: no device advertises the service", rejected)
    raise NoTerminalFound(f"Locker not found: none of {len(candidates)} candidate(s) is the expected terminal", rejected)
