"""Message framing and chunking (§7.3)."""

from __future__ import annotations

import time

MAX_MESSAGE = 2048
FLAG_FIRST = 0x01
FLAG_LAST = 0x02
REASSEMBLY_TIMEOUT = 2.0


class FramingError(ValueError):
    """The receiver must drop the connection."""


def chunk_message(message: bytes, chunk_size: int) -> list[bytes]:
    """Split ``message`` into chunks of at most ``chunk_size`` bytes (flags byte included).

    ``chunk_size`` is ``MTU - 3`` (§7.2). The FIRST chunk's data starts with
    the message length as uint16 big endian (length of the message itself,
    not counting these 2 bytes).
    """
    if len(message) > MAX_MESSAGE:
        raise FramingError(f"message of {len(message)} bytes exceeds {MAX_MESSAGE}")
    if chunk_size < 4:
        raise FramingError("chunk size must be at least 4 (flags + length + 1 data byte)")
    payload = len(message).to_bytes(2, "big") + message
    per_chunk = chunk_size - 1
    pieces = [payload[i : i + per_chunk] for i in range(0, len(payload), per_chunk)]
    chunks = []
    for i, piece in enumerate(pieces):
        flags = (FLAG_FIRST if i == 0 else 0) | (FLAG_LAST if i == len(pieces) - 1 else 0)
        chunks.append(bytes([flags]) + piece)
    return chunks


class Reassembler:
    """Collects chunks into messages. Any violation raises :class:`FramingError`.

    Errors (v0.4): a chunk without FIRST while no message is in progress, a
    FIRST chunk while one is in progress, reserved flag bits set, announced
    length > 2048 or exceeded, a LAST chunk that does not complete exactly the
    announced length, and (via :meth:`check_timeout`) a message incomplete 2 s
    after its FIRST chunk. The length field counts the message bytes only.
    A message is delivered on its LAST chunk.
    """

    def __init__(self, clock=time.monotonic, timeout: float = REASSEMBLY_TIMEOUT):
        self._clock = clock
        self._timeout = timeout
        self._buf: bytearray | None = None
        self._expected = 0
        self._started = 0.0

    @property
    def in_progress(self) -> bool:
        return self._buf is not None

    def check_timeout(self) -> None:
        if self._buf is not None and self._clock() - self._started > self._timeout:
            self._buf = None
            raise FramingError("message incomplete 2 s after its FIRST chunk")

    def feed(self, chunk: bytes) -> bytes | None:
        """Feed one chunk; returns the complete message or ``None``."""
        self.check_timeout()
        if len(chunk) < 1:
            raise FramingError("empty chunk")
        flags, data = chunk[0], chunk[1:]
        if flags & ~(FLAG_FIRST | FLAG_LAST):
            raise FramingError("reserved flag bits set")
        if flags & FLAG_FIRST:
            if self._buf is not None:
                raise FramingError("FIRST chunk while a message is in progress")
            if len(data) < 2:
                raise FramingError("FIRST chunk too short for the length field")
            self._expected = int.from_bytes(data[:2], "big")
            if self._expected > MAX_MESSAGE:
                raise FramingError("announced length > 2048")
            self._buf = bytearray()
            self._started = self._clock()
            data = data[2:]
        elif self._buf is None:
            raise FramingError("chunk without FIRST")
        self._buf += data
        if len(self._buf) > self._expected:
            self._buf = None
            raise FramingError("announced length exceeded")
        if not flags & FLAG_LAST:
            return None
        if len(self._buf) != self._expected:
            self._buf = None
            raise FramingError("LAST chunk does not complete the announced length")
        msg = bytes(self._buf)
        self._buf = None
        return msg
