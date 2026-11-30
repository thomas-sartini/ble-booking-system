"""In-memory transport between :class:`AppSession` and :class:`TerminalSession`.

Every message goes through the real framing code (chunking + reassembly) in
both directions. ``wire`` records the reassembled messages as they cross the
link, which lets tests compare a whole session with the vector file.
"""

from __future__ import annotations

from collections import deque
from typing import Callable

from .app import ConnectionLost
from .framing import Reassembler, chunk_message
from .terminal import TerminalSession

Hook = Callable[[bytes], bytes | None]


class MemoryLink:
    def __init__(self, session: TerminalSession, chunk_size: int = 244, a2t_hook: Hook | None = None, t2a_hook: Hook | None = None):
        self.session = session
        self.chunk_size = chunk_size
        self.a2t_hook = a2t_hook
        self.t2a_hook = t2a_hook
        self._term_rx = Reassembler()
        self._app_rx = Reassembler()
        self._inbox: deque[bytes] = deque()
        self.wire: list[tuple[str, bytes]] = []
        self.app_closed = False

    async def send(self, message: bytes) -> None:
        if self.app_closed or self.session.closed:
            raise ConnectionLost("connection closed")
        if self.a2t_hook:
            message = self.a2t_hook(message)
            if message is None:
                return  # dropped
        for chunk in chunk_message(message, self.chunk_size):
            msg = self._term_rx.feed(chunk)
            if msg is None:
                continue
            self.wire.append(("a2t", msg))
            for out in self.session.handle(msg):
                if self.t2a_hook:
                    out = self.t2a_hook(out)
                    if out is None:
                        continue
                self.wire.append(("t2a", out))
                for ch in chunk_message(out, self.chunk_size):
                    complete = self._app_rx.feed(ch)
                    if complete is not None:
                        self._inbox.append(complete)

    async def recv(self, timeout: float) -> bytes:
        if self._inbox:
            return self._inbox.popleft()
        raise ConnectionLost("no message from terminal (closed or timed out)")

    async def close(self) -> None:
        self.app_closed = True
