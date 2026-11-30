"""BLE central transport with bleak (§7.1, §7.2). Acts as the app against a real terminal."""

from __future__ import annotations

import asyncio
import time

from bleak import BleakClient, BleakScanner

from .app import ConnectionLost
from .discovery import Candidate, order_by_rssi
from .framing import FramingError, Reassembler, chunk_message

# BLE Booking Service UUID (docs/ble-advertising-and-discovery.md §4). RX/TX are unchanged.
SERVICE_UUID = "fd698d10-c5c7-429b-9fb3-18a41dd73998"
RX_UUID = "8b0ed43e-09c3-46a3-8bb1-9ffd97e2eab8"  # app -> terminal, write with response
TX_UUID = "d576b251-4d71-41a3-8270-a62cd9d79769"  # terminal -> app, notify
SCAN_TIMEOUT = 10.0
CONNECT_TIMEOUT = 10.0


async def scan_candidates(timeout: float = SCAN_TIMEOUT) -> list[Candidate]:
    """Scan filtered by the service UUID only and return candidates, strongest RSSI first.

    The service UUID is checked again in code (the OS filter alone is not
    relied on). Name and RSSI are hints; the terminal is identified only by
    the signed ``HELLO_ACK`` after connecting (§7.2).
    """
    found = await BleakScanner.discover(timeout=timeout, return_adv=True, service_uuids=[SERVICE_UUID])
    candidates = []
    for device, adv in found.values():
        if SERVICE_UUID not in [u.lower() for u in adv.service_uuids]:
            continue
        candidates.append(Candidate(handle=device, rssi=adv.rssi, name=adv.local_name or device.name))
    return order_by_rssi(candidates)


class BleTransport:
    """Message transport over GATT with §7.3 framing. Use as ``async with``."""

    def __init__(self, device, chunk_size: int | None = None, verbose: bool = False):
        self.device = device
        self.chunk_size_override = chunk_size
        self.verbose = verbose
        self.client = BleakClient(device, timeout=CONNECT_TIMEOUT, disconnected_callback=self._on_disconnect)
        self._rx = Reassembler()
        self._inbox: asyncio.Queue = asyncio.Queue()
        self._closed = False

    def _on_disconnect(self, _client) -> None:
        self._closed = True
        self._inbox.put_nowait(None)

    def _on_notify(self, _char, data: bytearray) -> None:
        try:
            msg = self._rx.feed(bytes(data))
        except FramingError as exc:
            if self.verbose:
                print(f"[framing] {exc}; dropping connection")
            self._inbox.put_nowait(None)
            asyncio.ensure_future(self.close())
            return
        if msg is not None:
            self._inbox.put_nowait(msg)

    @property
    def chunk_size(self) -> int:
        if self.chunk_size_override:
            return self.chunk_size_override
        # bleak reports the ATT MTU; chunk = MTU - 3 (§7.2 step 3).
        return max(20, min(self.client.mtu_size - 3, 512))

    async def __aenter__(self):
        return await self.open()

    async def open(self):
        """Connect, check the service and characteristics, enable notifications (§7.2 steps 2-5)."""
        try:
            await self.client.connect()
        except Exception as exc:  # noqa: BLE001 - bleak raises platform-specific errors
            raise ConnectionLost(f"connect failed: {exc}") from exc
        if self.client.services.get_characteristic(RX_UUID) is None or self.client.services.get_characteristic(TX_UUID) is None:
            await self.client.disconnect()
            raise ConnectionLost("terminal service or characteristics missing")
        await self.client.start_notify(TX_UUID, self._on_notify)
        if self.verbose:
            print(f"[ble] connected to {self.device.address}, chunk size {self.chunk_size}")
        return self

    async def __aexit__(self, *exc):
        await self.close()

    async def send(self, message: bytes) -> None:
        if self._closed:
            raise ConnectionLost("disconnected")
        for chunk in chunk_message(message, self.chunk_size):
            await self.client.write_gatt_char(RX_UUID, chunk, response=True)

    async def recv(self, timeout: float) -> bytes:
        deadline = time.monotonic() + timeout
        while True:
            try:
                msg = await asyncio.wait_for(self._inbox.get(), timeout=max(0.05, min(0.5, deadline - time.monotonic())))
            except asyncio.TimeoutError:
                try:
                    self._rx.check_timeout()
                except FramingError as exc:
                    await self.close()
                    raise ConnectionLost(str(exc)) from exc
                if time.monotonic() >= deadline:
                    raise ConnectionLost("timeout waiting for the terminal")
                continue
            if msg is None:
                raise ConnectionLost("terminal disconnected")
            return msg

    async def close(self) -> None:
        if not self._closed:
            self._closed = True
            try:
                await self.client.disconnect()
            except Exception:  # noqa: BLE001 - best effort
                pass
