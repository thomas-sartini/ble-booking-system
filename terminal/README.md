# Terminal

The terminal is the electronics inside a lending box. An **Arduino Nano ESP32** guards one
resource: it unlocks the box when a phone checks in with a valid booking and locks it again at
check-out. It talks to the mobile app over Bluetooth Low Energy (BLE protocol v4) and works
without Internet access.

| Document | Content |
|---|---|
| This README | What the terminal is, the folders, and the quick start |
| [CODE-DOCUMENTATION.md](CODE-DOCUMENTATION.md) | How the firmware works: architecture, modules, state machines, records, storage |
| [firmware/booking_terminal/README.md](firmware/booking_terminal/README.md) | Toolchain, build and flash, provisioning, serial log, tests on the host and on the box |
| [firmware/README.md](firmware/README.md) | The hardware bring-up sketches T1 to T6 |
| [BLE Access Protocol](../docs/specs/ble/protocol.md) | The binding contract between terminal, app, backend and web |
| [Hardware assembly](../docs/hardware/assembly.md) | Enclosure, latch, power supply and wiring of the box |
| [Hardware bring-up tests](../docs/hardware/bring-up-tests.md) | Hardware test results and known hardware limits |

## What the terminal does

1. **It advertises** the BLE Booking Service so that the app can find it nearby.
2. **It opens a secure channel.** The app opens an L2CAP channel and runs TLS 1.2 against the
   terminal's certificate. The app pins the terminal key it got from the backend.
3. **It checks the request.**
   - *Check-in:* the phone shows a ticket signed by the backend and proves with its device key
     that the ticket is its own.
   - *Check-out:* the phone proves that it holds the device key of the active loan.
   - *Query:* the phone asks for the result of an earlier operation, for example after a lost
     connection.
4. **It records, then moves the latch.** Every check-in and check-out is written to flash as a
   receipt signed by the terminal, and only then is the latch released or locked.
5. **It syncs through the phones.** Phones bring signed updates from the backend (time,
   acknowledged receipts) and carry pending receipts back to it.
6. **It ends forgotten loans.** 15 minutes after the booking end the terminal ends the loan on
   its own with a signed `AUTO_END` receipt and locks, once the door is closed. While the door
   is open it warns every 10 seconds.

Green light and one beep mean success, red light and three beeps a rejection, yellow light and
two long beeps an open door.

## Folders

```
terminal/
  README.md                 this file
  CODE-DOCUMENTATION.md     how the firmware works
  firmware/
    README.md               the hardware bring-up sketches
    booking_terminal/       the terminal firmware (Arduino sketch)
      booking_terminal.ino    setup() and loop()
      src/                    the modules, grouped by topic (config, ble, session, protocol,
                              access, crypto, device, setup)
      tests/                  host tests and check scripts for a real terminal
      README.md               build, flash, provision, test
    hardware_tests/         T1 to T6: one sketch per hardware part, T6 runs the loan flow
                            from the Serial Monitor
```

## Hardware

| Part | Connection |
|---|---|
| Arduino Nano ESP32 (ESP32-S3) | the controller; its built-in RGB LED shines through a light pipe |
| MG90S servo (latch) | signal D9, 5 V from the power adapter |
| Reed contact (door) | D2 to GND, internal pull-up: LOW = closed |
| Active buzzer | D3 |
| DS3231 clock | I²C: SDA A4, SCL A5 |
| Setup jumper | D4 to GND at boot selects setup mode |

The full wiring and the power concept are in
[assembly.md](../docs/hardware/assembly.md).

## Quick start

The details of each step are in the
[firmware README](firmware/booking_terminal/README.md).

1. **Install the toolchain:** board package `arduino:esp32` 2.0.18-arduino.5, libraries
   NimBLE-Arduino 2.6.0, ArduinoJson 7 and RTClib.
2. **Build and flash** from the repository root (`<PORT>` is the board's port, e.g. `COM5`):

   ```sh
   arduino-cli compile --fqbn arduino:esp32:nano_nora --build-path build/terminal \
     --build-property "compiler.cpp.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" \
     --build-property "compiler.c.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" \
     terminal/firmware/booking_terminal
   arduino-cli upload -p <PORT> --fqbn arduino:esp32:nano_nora --input-dir build/terminal \
     terminal/firmware/booking_terminal
   ```

3. **Provision:** put the jumper from D4 to GND, restart, and in the Serial Monitor (115200 baud,
   line ending "Newline") send `{"cmd":"keygen"}`. Register the terminal in the web admin with
   the returned public key, then send `{"cmd":"provision","bundle":{…},"label":"Box 01"}` with the
   bundle from the web admin.
4. **Run:** remove the jumper and restart. The terminal advertises with its label and the app can
   check in.
5. **Test without a board:**

   ```sh
   MBEDTLS_SRC=<folder>/mbedtls-2.28.7 python terminal/firmware/booking_terminal/tests/run_host_tests.py
   ```

## Security in the prototype

- The terminal only accepts tickets signed by the backend keys it was provisioned with, and
  every action needs a fresh signature by the phone's device key.
- All application messages run inside TLS; there is no plaintext mode.
- Flash and NVS are **not encrypted** in the prototype: someone who opens the box can read the
  terminal's identity key over USB (protocol §10.8).
- The development builds (`SETUP_MODE_DEV`, `CHECKIN_FIXTURE_DEV`) let anyone with a USB cable
  reprovision the terminal or open the box. Never leave them on a box in use.
