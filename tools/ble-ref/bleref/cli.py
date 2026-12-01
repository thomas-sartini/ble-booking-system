"""Command line interface: ``python -m bleref <command>`` (§17)."""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
import time
import uuid
from pathlib import Path

from . import testkeys as tk
from .crypto import CryptoError, load_private_key_pem, load_public_key_b64u, public_b64u, public_bytes
from .encoding import dkid, is_kid, is_uuid_v4
from .protocol import TYP_TICKET, TYP_UPDATE, jws_sign, ticket_claims, update_claims

ATTACKS = {
    "replay": "replay recorded traffic of an earlier session",
    "reuse-ticket": "present an already used ticket again",
    "wrong-device": "present a copied ticket with another device key",
    "wrong-terminal": "present a ticket for another terminal",
    "clock-rollback": "try to turn the terminal clock back with an old update",
    "tamper": "change bytes of encrypted frames in flight",
}


def warn(msg: str) -> None:
    print(f"[ble-ref] {msg}", file=sys.stderr)


def load_key(spec: str):
    """``test:<name>`` (built-in TEST-ONLY key) or a path to a PKCS#8 PEM file."""
    if spec.startswith("test:"):
        name = spec[5:]
        if name not in tk.KEY_LABELS:
            raise SystemExit(f"unknown test key '{name}', choose from {', '.join(tk.KEY_LABELS)}")
        return tk.key(name)
    try:
        return load_private_key_pem(Path(spec).read_bytes())
    except (OSError, ValueError, CryptoError) as exc:
        raise SystemExit(f"cannot load key {spec}: {exc}") from exc


def public_key_arg(spec: str) -> str:
    """b64u public key, or ``test:<name>`` for the public part of a test key."""
    if spec.startswith("test:"):
        return public_b64u(load_key(spec))
    try:
        load_public_key_b64u(spec)
    except CryptoError as exc:
        raise SystemExit(f"invalid public key: {exc}") from exc
    return spec


def uuid_arg(value: str) -> str:
    if not is_uuid_v4(value):
        raise argparse.ArgumentTypeError("must be a lowercase UUID v4")
    return value


def local_name_arg(value: str) -> str:
    """Local Name rules (discovery doc §5.2): display label only, plain ASCII, at most 20 characters."""
    if not value or len(value) > 20 or not value.isascii() or not value.isprintable():
        raise argparse.ArgumentTypeError("name must be 1-20 printable ASCII characters")
    return value


def kid_arg(value: str) -> str:
    if not is_kid(value):
        raise argparse.ArgumentTypeError("kid must match [a-z0-9-]{1,32}")
    return value


# --------------------------------------------------------------------------- mint


def cmd_mint_ticket(a) -> int:
    key = load_key(a.key)
    if not a.key.startswith("test:"):
        warn("signing with a key file: make sure it is a TEST key, never the production ticket key")
    iat = a.iat if a.iat is not None else int(time.time())
    claims = ticket_claims(a.jti or str(uuid.uuid4()), a.bid, a.rid, a.tid, public_key_arg(a.dpk), a.bend if a.bend is not None else iat + 3600, iat)
    token = jws_sign(key, a.kid, TYP_TICKET, claims)
    print(json.dumps({"ticket": token, "claims": claims}, indent=2) if a.json else token)
    return 0


def cmd_mint_update(a) -> int:
    key = load_key(a.key)
    if not a.key.startswith("test:"):
        warn("signing with a key file: make sure it is a TEST key, never the production ticket key")
    claims = update_claims(a.tid, a.iat if a.iat is not None else int(time.time()), a.ack)
    token = jws_sign(key, a.kid, TYP_UPDATE, claims)
    print(json.dumps({"update": token, "claims": claims}, indent=2) if a.json else token)
    return 0


def cmd_keys(a) -> int:
    out = {"WARNING": tk.WARNING}
    for name in tk.KEY_LABELS:
        k = tk.key(name)
        out[name] = {"public_b64u": public_b64u(k), "dkid": dkid(public_bytes(k))}
    print(json.dumps(out, indent=2))
    return 0


# --------------------------------------------------------------------------- BLE client


async def _ble_session(a, action):
    """§7.2: scan by service UUID, try candidates by RSSI, keep the one whose HELLO_ACK verifies."""
    from .app import AppSession
    from .ble_client import BleTransport, scan_candidates
    from .discovery import run_on_verified_terminal

    terminal_key = public_key_arg(a.terminal_key)
    device_key = load_key(a.device_key)
    candidates = await scan_candidates(a.scan_timeout)
    if a.verbose:
        for c in candidates:
            print(f"[scan] {c.handle.address} rssi {c.rssi} name {c.name!r}")
    sessions = []

    async def open_transport(cand):
        return await BleTransport(cand.handle, chunk_size=a.chunk_size, verbose=a.verbose).open()

    def make_session(transport):
        session = AppSession(transport, tid=a.tid, rid=a.rid, terminal_public_key=terminal_key, device_key=device_key, plaintext=a.plaintext)
        sessions.append(session)
        return session

    def on_reject(cand, exc):
        warn(f"candidate {cand.handle.address} (rssi {cand.rssi}) rejected: {exc}")

    try:
        return await run_on_verified_terminal(candidates, open_transport, make_session, action, on_reject)
    finally:
        if a.verbose and sessions:
            for direction, msg in sessions[-1].log:
                print(f"{direction} {json.dumps(msg)}")


def _run_ble(a, action) -> int:
    from .app import ConnectionLost, TerminalError, VerificationError

    if a.plaintext:
        warn("plaintext mode (BLE_PLAINTEXT_DEV): only works against development firmware")
    try:
        outcome = asyncio.run(_ble_session(a, action))
    except TerminalError as exc:
        print(json.dumps({"error": exc.code, "final": exc.final}))
        return 2
    except (VerificationError, ConnectionLost) as exc:
        print(json.dumps({"error": type(exc).__name__, "detail": str(exc)}))
        return 3
    print(json.dumps({"receipt": outcome.receipt, "related": outcome.related, "sync": outcome.sync_result}, indent=2))
    return 0


def _update_arg(a):
    return Path(a.update[1:]).read_text().strip() if a.update and a.update.startswith("@") else a.update


def cmd_checkin(a) -> int:
    ticket = Path(a.ticket[1:]).read_text().strip() if a.ticket.startswith("@") else a.ticket
    op = a.op or str(uuid.uuid4())
    warn(f"op = {op} (keep it for 'query' if the result is unknown)")
    return _run_ble(a, lambda s: s.check_in(op, ticket, update=_update_arg(a), sync=not a.no_sync))


def cmd_checkout(a) -> int:
    op = a.op or str(uuid.uuid4())
    warn(f"op = {op} (keep it for 'query' if the result is unknown)")
    return _run_ble(a, lambda s: s.check_out(op, a.bid, update=_update_arg(a), sync=not a.no_sync))


def cmd_query(a) -> int:
    return _run_ble(a, lambda s: s.query(a.op, a.bid, a.act, update=_update_arg(a), sync=not a.no_sync))


# --------------------------------------------------------------------------- fake terminal


def cmd_fake_terminal(a) -> int:
    import logging

    from .fake_terminal import serve
    from .terminal import Clock, Terminal

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(name)s %(message)s")
    backend = load_key(a.backend_key)
    terminal = Terminal(
        tid=a.tid,
        rid=a.rid,
        identity_key=load_key(a.identity_key),
        backend_keys={a.kid: backend.public_key()},
        clock=Clock(trusted=not a.untrusted_clock),
    )
    try:
        asyncio.run(serve(terminal, plaintext=a.plaintext, chunk_size=a.chunk_size, name=a.name))
    except KeyboardInterrupt:
        pass
    return 0


def cmd_attack(a) -> int:
    warn(f"attack {a.attack}: {ATTACKS[a.attack]}")
    warn("not implemented yet: attack logic is planned for T-116 (S5, ER-13)")
    return 2


# --------------------------------------------------------------------------- parser


def _ble_args(p, need_ticket=False):
    p.add_argument("--tid", type=int, required=True, help="expected terminal ID, verified in the signed HELLO_ACK (not a scan filter)")
    p.add_argument("--rid", type=int, required=True, help="expected resource ID, verified in the signed HELLO_ACK")
    p.add_argument("--scan-timeout", type=float, default=10.0, help="scan duration in seconds (default 10)")
    p.add_argument("--terminal-key", required=True, help="terminal public key (b64u) or test:terminal")
    p.add_argument("--device-key", default="test:device", help="device private key: PEM file or test:<name> (default test:device)")
    p.add_argument("--update", help="terminal update JWS to send in SYNC (or @file)")
    p.add_argument("--no-sync", action="store_true", help="skip SYNC")
    p.add_argument("--plaintext", action="store_true", help="stage 1 / BLE_PLAINTEXT_DEV terminals only")
    p.add_argument("--chunk-size", type=int, help="override chunk size (default: MTU - 3)")
    p.add_argument("-v", "--verbose", action="store_true", help="print decrypted messages")


def build_parser() -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(prog="ble-ref", description="BLE Access Protocol v1 reference tool. TEST-ONLY.")
    sub = ap.add_subparsers(dest="command", required=True)

    p = sub.add_parser("mint-ticket", help="create a check-in ticket JWS (§6.1)")
    p.add_argument("--key", default="test:backend", help="signing key: PEM file or test:backend (default)")
    p.add_argument("--kid", type=kid_arg, default=tk.TEST_KID)
    p.add_argument("--bid", type=int, required=True)
    p.add_argument("--rid", type=int, required=True)
    p.add_argument("--tid", type=int, required=True)
    p.add_argument("--dpk", default="test:device", help="device public key b64u or test:<name> (default test:device)")
    p.add_argument("--iat", type=int, help="issued at, epoch s (default now)")
    p.add_argument("--bend", type=int, help="booking end, epoch s (default iat + 3600)")
    p.add_argument("--jti", type=uuid_arg, help="ticket ID (default random)")
    p.add_argument("--json", action="store_true", help="print claims too")
    p.set_defaults(func=cmd_mint_ticket)

    p = sub.add_parser("mint-update", help="create a terminal update JWS (§6.2)")
    p.add_argument("--key", default="test:backend")
    p.add_argument("--kid", type=kid_arg, default=tk.TEST_KID)
    p.add_argument("--tid", type=int, required=True)
    p.add_argument("--ack", type=int, default=0)
    p.add_argument("--iat", type=int, help="trusted time, epoch s (default now)")
    p.add_argument("--json", action="store_true")
    p.set_defaults(func=cmd_mint_update)

    p = sub.add_parser("keys", help="print the public parts of the built-in TEST-ONLY keys")
    p.set_defaults(func=cmd_keys)

    p = sub.add_parser("checkin", help="check in at a real terminal (BLE)")
    _ble_args(p)
    p.add_argument("--ticket", required=True, help="ticket JWS or @file")
    p.add_argument("--op", type=uuid_arg, help="operation ID (default random)")
    p.set_defaults(func=cmd_checkin)

    p = sub.add_parser("checkout", help="check out at a real terminal (BLE)")
    _ble_args(p)
    p.add_argument("--bid", type=int, required=True)
    p.add_argument("--op", type=uuid_arg)
    p.set_defaults(func=cmd_checkout)

    p = sub.add_parser("query", help="ask a real terminal for the result of an operation (BLE, §11.3)")
    _ble_args(p)
    p.add_argument("--op", type=uuid_arg, required=True)
    p.add_argument("--bid", type=int, required=True, help="bid of the original operation")
    p.add_argument("--act", choices=["CHECK_IN", "CHECK_OUT"], required=True, help="act of the original operation")
    p.set_defaults(func=cmd_query)

    p = sub.add_parser("fake-terminal", help="act as a terminal (BLE peripheral, experimental, needs bless)")
    p.add_argument("--tid", type=int, default=tk.TID)
    p.add_argument("--rid", type=int, default=tk.RID)
    p.add_argument("--identity-key", default="test:terminal")
    p.add_argument("--backend-key", default="test:backend", help="key whose public part verifies tickets")
    p.add_argument("--kid", type=kid_arg, default=tk.TEST_KID)
    p.add_argument("--plaintext", action="store_true")
    p.add_argument("--untrusted-clock", action="store_true", help="start with an UNTRUSTED clock")
    p.add_argument("--chunk-size", type=int, default=20)
    p.add_argument("--name", type=local_name_arg, default="Lending Station", help="neutral display name in the advertisement (ASCII, max 20 chars, no IDs)")
    p.set_defaults(func=cmd_fake_terminal)

    p = sub.add_parser("attack", help="ER-13 attack demonstrations (structure only, T-116)")
    p.add_argument("attack", choices=sorted(ATTACKS))
    p.set_defaults(func=cmd_attack)
    return ap


def main(argv=None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)
