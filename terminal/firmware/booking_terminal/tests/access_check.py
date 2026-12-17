"""Check the records, the latch and the feedback on the real box, without the app.

Needs the development build with CHECKIN_FIXTURE_DEV on a provisioned terminal with a TRUSTED
clock (normal mode). The USB test commands of that build run a CHECK_IN with the TEST-ONLY device
key of tools/ble-ref/ble-test-vectors.json; this script checks the answers and the receipt signatures
with the terminal public key and asks you to open and close the door at some steps. It DELETES
ALL RECORDS of the terminal (loan, events, receipts). Never use it on a box that guards anything.

Power for the servo: 5 V adapter on K1/K3, the Nano on the laptop USB, K4 jumpered to a GND pin
of the Nano, the USB-C cable of the box unplugged.

Setup:  pip install pyserial cryptography
Usage:  python access_check.py COM7 --terminal-key <publicKey>

The terminal public key is the publicKey that {"cmd":"keygen"} printed during provisioning; the
backend stores it as public_key of the terminal. The web admin shows only its fingerprint.
"""

import argparse
import base64
import json
import sys
import time
import uuid

import serial
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import encode_dss_signature

ANSWER_TIMEOUT = 5.0
DKID = "6eKELOPC1xF8xKNJWprDIQ"  # dkid of the TEST-ONLY device key

results: list[tuple[str, bool, str]] = []


def report(name: str, ok: bool, detail: str = "") -> None:
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name}{': ' + detail if detail else ''}")


def b64u_decode(text: str) -> bytes:
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


class Terminal:
    def __init__(self, port: str):
        self.serial = serial.Serial(port, 115200, timeout=0.2)
        time.sleep(0.5)
        self.serial.reset_input_buffer()

    def send(self, command: dict, timeout: float = ANSWER_TIMEOUT) -> dict:
        self.serial.write(json.dumps(command).encode() + b"\n")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            text = self.serial.readline().decode("utf-8", errors="replace").strip()
            if text.startswith("{"):
                return json.loads(text)
            if text:
                print(f"      log: {text}")
        return {}

    def state(self) -> dict:
        return self.send({"cmd": "testState"})

    def check_in(self, bid: int, bend: int, op: str | None = None, jti: str | None = None) -> dict:
        # The terminal checks the ticket time window again after the proof (section 10.3), so
        # the ticket is valid around the terminal's own time, whatever the booking end is.
        now = self.state()["now"]
        return self.send({"cmd": "testCheckIn", "bid": bid, "bend": bend,
                          "nbf": now - 60, "exp": now + 600,
                          "op": op or str(uuid.uuid4()), "jti": jti or str(uuid.uuid4())})


def receipt_valid(receipt: dict, key: ec.EllipticCurvePublicKey) -> bool:
    fields = ["tid", "rid", "en", "op", "act", "bid", "dkid", "jti", "ts", "tq"]
    text = "BLEBK1|RCPT|" + "|".join(str(receipt[f]) for f in fields)
    sig = b64u_decode(receipt["sig"])
    try:
        key.verify(encode_dss_signature(int.from_bytes(sig[:32], "big"), int.from_bytes(sig[32:], "big")),
                   text.encode(), ec.ECDSA(hashes.SHA256()))
        return True
    except InvalidSignature:
        return False


def ask(text: str) -> None:
    input(f"\n>>> {text} Then press Enter.")


def wait_for(terminal: Terminal, field: str, value, seconds: float = 3.0) -> dict:
    deadline = time.monotonic() + seconds
    state = terminal.state()
    while state.get(field) != value and time.monotonic() < deadline:
        time.sleep(0.3)
        state = terminal.state()
    return state


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("port")
    parser.add_argument("--terminal-key", required=True)
    args = parser.parse_args()
    key = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), b64u_decode(args.terminal_key))
    terminal = Terminal(args.port)

    state = terminal.state()
    report("fixture build answers", state.get("ok") is True, json.dumps(state))
    if not state.get("ok"):
        return 1
    report("records ready", state.get("ready") is True)
    report("clock trusted", state.get("clock") == "trusted")
    now = state["now"]

    # 1. Empty records, door closed: the latch locks.
    ask("Close the door.")
    report("erase records", terminal.send({"cmd": "testErase"}).get("ok") is True)
    state = wait_for(terminal, "latch", "locked", 4.0)
    report("no loan: latch locks with the door closed", state.get("latch") == "locked" and state.get("loan") is None,
           json.dumps(state))
    ask("Check: latch locked, LED blinks green every 5 s.")

    # 2. CHECK_IN: receipt, latch released, green + one beep.
    op, jti = str(uuid.uuid4()), str(uuid.uuid4())
    answer = terminal.check_in(9001, now + 3600, op, jti)
    receipt = answer.get("result", {}).get("receipt", {})
    report("CHECK_IN ok", answer.get("ok") is True, json.dumps(answer))
    report("receipt fields", receipt.get("en") == 1 and receipt.get("act") == "CHECK_IN" and
           receipt.get("bid") == 9001 and receipt.get("op") == op and receipt.get("jti") == jti and
           receipt.get("dkid") == DKID and receipt.get("tq") == "T")
    report("receipt signature", bool(receipt) and receipt_valid(receipt, key))
    state = terminal.state()
    report("latch released, loan active", state.get("latch") == "released" and
           (state.get("loan") or {}).get("bid") == 9001, json.dumps(state))
    ask("Check: latch released, green 3 s, one short beep.")

    # 3. Same op again: same receipt, no new event.
    again = terminal.check_in(9001, now + 3600, op, jti)
    report("repeated op: saved receipt", again.get("result", {}).get("receipt") == receipt)
    report("repeated op: no new event", terminal.state().get("last") == 1)

    # 4. Rejections: red 2 s, three beeps; latch unchanged.
    report("same jti: TICKET_USED", terminal.check_in(9002, now + 3600, jti=jti).get("error") == "TICKET_USED")
    report("same booking: ALREADY_STARTED", terminal.check_in(9001, now + 3600).get("error") == "ALREADY_STARTED")
    report("other booking: RESOURCE_IN_USE", terminal.check_in(9002, now + 3600).get("error") == "RESOURCE_IN_USE")
    report("same op, other booking: OP_CONFLICT", terminal.check_in(9002, now + 3600, op).get("error") == "OP_CONFLICT")
    report("rejections: latch unchanged", terminal.state().get("latch") == "released")

    # 5. Overdue loan (T-120). a) Door open: the loan stays, the box warns every 10 s and a new
    #    CHECK_IN gets DOOR_OPEN; once the door is closed it writes one AUTO_END and locks.
    ask("Open the door and keep it open.")
    report("erase records", terminal.send({"cmd": "testErase"}).get("ok") is True)
    overdue = terminal.check_in(9101, now - 1000)
    report("overdue loan created", overdue.get("ok") is True, json.dumps(overdue))
    state = wait_for(terminal, "overdueWarning", True, 3.0)
    report("overdue, door open: loan kept, warning on", state.get("overdue") is True and
           state.get("overdueWarning") is True and (state.get("loan") or {}).get("bid") == 9101 and
           state.get("latch") == "released" and state.get("last") == 1, json.dumps(state))
    answer = terminal.check_in(9102, now + 3600)
    report("overdue, door open: new CHECK_IN gets DOOR_OPEN", answer.get("error") == "DOOR_OPEN", json.dumps(answer))
    ask("Check for about 20 s: yellow 3 s with two long beeps, repeated every 10 s. "
        "Now close the door and leave it closed.")
    state = wait_for(terminal, "latch", "locked", 4.0)
    report("door closed: AUTO_END written, latch locked", state.get("loan") is None and state.get("last") == 2 and
           state.get("latch") == "locked" and state.get("overdueWarning") is False, json.dumps(state))
    receipts = terminal.send({"cmd": "testSync"}).get("result", {}).get("receipts", [])
    auto_end = receipts[1] if len(receipts) == 2 else {}
    report("AUTO_END receipt", auto_end.get("act") == "AUTO_END" and auto_end.get("bid") == 9101 and
           auto_end.get("en") == 2 and auto_end.get("op") == "-" and auto_end.get("jti") == "-" and
           auto_end.get("dkid") == DKID and auto_end.get("tq") == "T", json.dumps(receipts))
    report("AUTO_END signature", bool(auto_end) and receipt_valid(auto_end, key))
    time.sleep(3.0)
    report("AUTO_END only once", terminal.state().get("last") == 2)

    # b) Door closed when the loan becomes overdue: AUTO_END and lock at once.
    report("erase records", terminal.send({"cmd": "testErase"}).get("ok") is True)
    wait_for(terminal, "latch", "locked", 4.0)
    overdue = terminal.check_in(9201, now - 1000)
    report("overdue loan created (door closed)", overdue.get("ok") is True, json.dumps(overdue))
    time.sleep(1.0)
    state = wait_for(terminal, "latch", "locked", 4.0)
    report("door closed: AUTO_END at once, latch locked", state.get("loan") is None and state.get("last") == 2 and
           state.get("latch") == "locked", json.dumps(state))
    time.sleep(3.0)
    report("AUTO_END only once (door closed)", terminal.state().get("last") == 2)

    # 6. Lock aborted by the door. Step 5b ends with the latch locked, so a CHECK_IN releases it first.
    report("CHECK_IN releases the latch", terminal.check_in(9301, now + 3600).get("ok") is True)
    ask("Open the door and keep it open.")
    report("erase records", terminal.send({"cmd": "testErase"}).get("ok") is True)
    ask("Close the door and pull it open again at once, while the latch is turning.")
    state = wait_for(terminal, "latch", "released", 2.0)
    report("door pulled while locking: latch released", state.get("latch") == "released" and
           state.get("pendingLock") is True, json.dumps(state))
    ask("Check: yellow 3 s, two long beeps. Now close the door and leave it closed.")
    state = wait_for(terminal, "latch", "locked", 4.0)
    report("door closed again: latch locks", state.get("latch") == "locked" and state.get("pendingLock") is False,
           json.dumps(state))

    print("\nRestart check (manual): run a CHECK_IN, unplug and replug USB, then {\"cmd\":\"testState\"}:"
          " the loan must still be there and the latch released.")
    print("Overdue restart check (manual): open the door, run a CHECK_IN with a bend 1000 s in the past,"
          " unplug and replug USB: the warning starts again; close the door: one AUTO_END, latch locked.")
    failed = [name for name, ok, _ in results if not ok]
    print(f"\n{len(results) - len(failed)} of {len(results)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
