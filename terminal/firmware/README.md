# Terminal firmware tests (Arduino Nano ESP32)

The BLE advertising firmware is in [`ble_advertising/`](ble_advertising/README.md), with its own build and test steps. The rest of this README covers the test sketches.

Bring-up sketches for the «Lending Station 01» prototype. T1 to T5 each test one part of the hardware. T6 runs the complete loan flow from the Serial Monitor, without Bluetooth.

| Folder | What it tests |
|---|---|
| `tests/T1_LED/` | RGB LED of the Nano (seen through the light pipe) |
| `tests/T2_Summer/` | Active buzzer on D3 |
| `tests/T3_Tuerkontakt/` | Door contact on D2 |
| `tests/T4_Uhr_RTC/` | Clock DS3231 (I²C) |
| `tests/T5_Servo_Kalibrierung/` | Servo on D9: set the centre, find the end positions of the latch |
| `tests/T6_Ausleihbox_Ablauf/` | Complete loan flow, controlled from the Serial Monitor |

Wiring, test results, deviations from the original hardware design and known limitations are in the [verification of the terminal hardware prototype](../../docs/verification/terminal-hardware-prototype.md).

## Setup

- Arduino IDE 2, board package «Arduino ESP32 Boards» 2.0.18-arduino.5, board «Arduino Nano ESP32».
- Tools → Pin Numbering → «By GPIO number (legacy)» for T5 and T6 (needed by ESP32Servo; otherwise compiling stops with an error message).
- Libraries: ESP32Servo 3.2.1, RTClib 2.1.4 (with Adafruit BusIO 1.17.4). NVS comes with the board package.
- Serial Monitor: 115200 baud, line ending «New Line».
- Power for T5 and T6: the servo needs the 5 V adapter, the Nano runs from the laptop over USB. A jumper connects the two grounds. The USB-C cable of the box stays unplugged, so the Nano never gets power from both sides.

## Build and upload

1. Open the sketch in the Arduino IDE, for example `tests/T1_LED/T1_LED.ino`.
2. Tools → Board → «Arduino Nano ESP32», Tools → Port → the port of the board.
3. Click Upload, then open the Serial Monitor.

## Order

1. T1 to T5 while building the box. T5 gives the two servo angles.
2. Enter `LOCK_ANGLE` and `RELEASE_ANGLE` in T6. Box 01 uses 100 and 10; they are already entered.
3. T6 to test the whole flow (`a` borrow, `z` return, `s` status, `v` verbose output, `h` help).

## T6 service commands

Each command is a whole line in the Serial Monitor.

| Command | When | What it does |
|---|---|---|
| `INIT EMPTY` | only when T6 reports «NICHT INITIALISIERT» (new board) | Stores «no loan», reads it back and locks. |
| `MIGRATE CONFIRM` | only when T6 reports «ALTZUSTAND GEFUNDEN» | Takes over the loan state saved by T6 version 9 or 10. |
| `TEST FEHLER` | only when the storage is OK | Simulates a storage error in RAM. Nothing is written, a restart clears it. Not listed by `h`. |

### Checking the error state

Orange with three short beeps means that the storage cannot be used. T6 then rejects every action and does not move the latch.

1. Door closed, no loan. Send `TEST FEHLER`: orange, three beeps. Then `a`: again orange and three beeps, the latch does not move.
2. Unplug and replug the USB cable. `s` shows «Speicher: OK» and «Ausleihe: keine».
3. Send `a`; the door stays closed. Then `TEST FEHLER` and `z`: orange, three beeps, the latch stays released.
4. Unplug and replug the USB cable. `s` shows «Ausleihe: aktiv». `z` locks as usual.

If the Serial Monitor does not reconnect by itself after replugging, open it again.

`TEST FEHLER` is meant for tests over USB only. The Bluetooth firmware must not accept it from the app.
