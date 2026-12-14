# Terminal firmware (Arduino Nano ESP32)

| Folder | Content |
|---|---|
| [`booking_terminal/`](booking_terminal/README.md) | The terminal firmware: BLE, TLS, check-in and check-out, records, latch. Build, flash and test steps are in its README; how the code works is in [CODE-DOCUMENTATION.md](../CODE-DOCUMENTATION.md). |
| `hardware_tests/` | Bring-up sketches for the «Lending Station 01» prototype, described below. |

## Hardware tests

T1 to T5 each test one part of the hardware. T6 runs the complete loan flow from the Serial
Monitor, without Bluetooth.

| Folder | What it tests |
|---|---|
| `hardware_tests/T1_LED/` | RGB LED of the Nano (seen through the light pipe) |
| `hardware_tests/T2_Buzzer/` | Active buzzer on D3 |
| `hardware_tests/T3_DoorContact/` | Door contact on D2 |
| `hardware_tests/T4_Clock_RTC/` | Clock DS3231 (I²C) |
| `hardware_tests/T5_Servo_Calibration/` | Servo on D9: set the centre, find the end positions of the latch |
| `hardware_tests/T6_Loan_Flow/` | Complete loan flow, controlled from the Serial Monitor |

Wiring and the changes from the original hardware design are in
[assembly.md](../../docs/hardware/assembly.md), the test results and known limitations in
[bring-up-tests.md](../../docs/hardware/bring-up-tests.md).

### Setup

- Arduino IDE 2, board package «Arduino ESP32 Boards» 2.0.18-arduino.5, board «Arduino Nano ESP32».
- Tools → Pin Numbering → «By GPIO number (legacy)» for T5 and T6 (needed by ESP32Servo; otherwise
  compiling stops with an error message).
- Libraries: ESP32Servo, RTClib 2.1.4 (with Adafruit BusIO). NVS comes with the board package.
- Serial Monitor: 115200 baud, line ending «New Line».
- Power for T5 and T6: the servo needs the 5 V adapter, the Nano runs from the laptop over USB. A
  jumper connects the two grounds. The USB-C cable of the box stays unplugged, so the Nano never
  gets power from both sides.

### Build and upload

1. Open the sketch in the Arduino IDE, for example `hardware_tests/T1_LED/T1_LED.ino`.
2. Tools → Board → «Arduino Nano ESP32», Tools → Port → the port of the board.
3. Click Upload, then open the Serial Monitor.

### Order

1. T1 to T5 while building the box. T5 gives the two servo angles.
2. Enter `LOCK_ANGLE` and `RELEASE_ANGLE` in T6. Box 01 uses 100 and 10; they are already entered.
3. T6 to test the whole flow.

### T6 commands

Each command is a whole line in the Serial Monitor.

| Command | What it does |
|---|---|
| `a` | Borrow (CHECK_IN): stores the loan, then releases the latch |
| `r` | Return (CHECK_OUT): only with an active loan and a closed door; stores, then locks |
| `s` | Status: loan, latch, door, clock and storage state |
| `v` | Verbose on/off: also reports servo, light and buzzer |
| `h` | Help |

Service commands:

| Command | When | What it does |
|---|---|---|
| `INIT EMPTY` | only when T6 reports «NOT INITIALIZED» (new board) | Stores «no loan», reads it back and locks. |
| `MIGRATE CONFIRM` | only when T6 reports «LEGACY STATE FOUND» | Takes over the loan state saved by T6 version 9 or 10. |
| `TEST ERROR` | only when the storage is OK | Simulates a storage error in RAM. Nothing is written, a restart clears it. Not listed by `h`. |

T6 version 16 is the English version of version 15. Its commands were renamed: `r` was `z` and
`TEST ERROR` was `TEST FEHLER`. The stored data did not change (NVS namespace `ausleihbox`, keys
`loan_v11` and `loan`), so a box keeps its state when it is updated.

### Checking the error state

Orange with three short beeps means that the storage cannot be used. T6 then rejects every action
and does not move the latch.

1. Door closed, no loan. Send `TEST ERROR`: orange, three beeps. Then `a`: again orange and three
   beeps, the latch does not move.
2. Unplug and replug the USB cable. `s` shows «Storage: OK» and «Loan: none».
3. Send `a`; the door stays closed. Then `TEST ERROR` and `r`: orange, three beeps, the latch
   stays released.
4. Unplug and replug the USB cable. `s` shows «Loan: active». `r` locks as usual.

If the Serial Monitor does not reconnect by itself after replugging, open it again.

`TEST ERROR` is meant for tests over USB only. The Bluetooth firmware does not have it.
