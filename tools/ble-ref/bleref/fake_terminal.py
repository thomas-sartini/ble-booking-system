"""``fake-terminal``: the reference terminal as a BLE peripheral (optional, needs ``bless``).

EXPERIMENTAL. Feasible on macOS through CoreBluetooth's CBPeripheralManager,
with these limits (see README):

* A macOS peripheral cannot disconnect a central. "Disconnect" here means the
  session is dropped and later writes are ignored until the app disconnects.
* Advertises the service UUID and a neutral Local Name (default "Lending
  Station", never the tid). CoreBluetooth decides how UUID and name are split
  between advertisement and scan response and may truncate the name.
* Advertising is not stopped per connection, and CoreBluetooth does not report
  connections, only notification subscriptions; a new session starts when the
  app subscribes to TX.
* The notification size per central is not exposed by ``bless``; the chunk
  size is fixed by ``--chunk-size`` (default 20 = MTU 23 - 3, always safe).
"""

from __future__ import annotations

import asyncio
import logging

from .ble_client import RX_UUID, SERVICE_UUID, TX_UUID
from .framing import FramingError, Reassembler, chunk_message
from .terminal import Terminal, TerminalSession

log = logging.getLogger("fake-terminal")


async def serve(terminal: Terminal, plaintext: bool = False, chunk_size: int = 20, name: str = "Lending Station") -> None:
    try:
        from bless import (  # type: ignore
            BlessServer,
            GATTAttributePermissions,
            GATTCharacteristicProperties,
        )
    except ImportError as exc:  # pragma: no cover
        raise SystemExit("fake-terminal needs 'bless': pip install -r requirements-peripheral.txt") from exc

    loop = asyncio.get_running_loop()
    # Neutral display name, no tid (§7.1, D-S13); the terminal is identified only by HELLO_ACK.
    server = BlessServer(name=name, loop=loop)
    state: dict = {"session": None, "rx": Reassembler(), "subscribed": 0}
    outbox: asyncio.Queue = asyncio.Queue()

    def new_session() -> None:
        state["session"] = terminal.connect(plaintext=plaintext)
        state["rx"] = Reassembler()
        log.info("session started")

    def on_write(characteristic, value, **_kwargs):
        if str(characteristic.uuid).lower() != RX_UUID:
            return
        session: TerminalSession | None = state["session"]
        if session is None or session.closed:
            new_session()
            session = state["session"]
        try:
            msg = state["rx"].feed(bytes(value))
        except FramingError as exc:
            log.warning("framing error: %s; session dropped", exc)
            state["session"] = None
            return
        if msg is None:
            return
        for out in session.handle(msg):
            for chunk in chunk_message(out, chunk_size):
                loop.call_soon_threadsafe(outbox.put_nowait, chunk)
        log.info("state %s", session.state)
        if session.closed:
            log.info("session closed (%s)", session.disconnect_reason or "CLOSING")

    def on_read(characteristic, **_kwargs):
        return characteristic.value

    server.read_request_func = on_read
    server.write_request_func = on_write

    await server.add_new_service(SERVICE_UUID)
    await server.add_new_characteristic(
        SERVICE_UUID, RX_UUID, GATTCharacteristicProperties.write, None, GATTAttributePermissions.writeable
    )
    await server.add_new_characteristic(
        SERVICE_UUID, TX_UUID, GATTCharacteristicProperties.notify, None, GATTAttributePermissions.readable
    )
    # bless drops the service UUID from the advertisement for names > 10 chars unless told otherwise.
    await server.start(prioritize_local_name=False)
    print(f"fake-terminal advertising service {SERVICE_UUID} as {name!r} (tid {terminal.tid}, rid {terminal.rid})")
    print(f"terminal public key {terminal.public_key_b64u}")
    print("TEST-ONLY. Ctrl-C to stop.")

    tx = server.get_characteristic(TX_UUID)
    try:
        while True:
            # Challenge timeout (§10.1).
            session = state["session"]
            if session is not None:
                for out in session.check_timeouts():
                    for chunk in chunk_message(out, chunk_size):
                        outbox.put_nowait(chunk)
            try:
                chunk = await asyncio.wait_for(outbox.get(), timeout=0.5)
            except asyncio.TimeoutError:
                continue
            tx.value = bytearray(chunk)
            while not server.update_value(SERVICE_UUID, TX_UUID):
                await asyncio.sleep(0.02)  # transmit queue full
    finally:
        await server.stop()
