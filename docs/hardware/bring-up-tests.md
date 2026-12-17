# Hardware Bring-up Tests

Before the terminal firmware ran on the box, we tested the assembled "Lending Station 01" with six small test sketches. Each of the sketches T1 to T5 tests one part of the hardware. T6 runs the complete loan flow from the Serial Monitor, without Bluetooth, and keeps the loan state in flash memory.

The tests ran on 20 November 2026. The error state and the missing clock were tested on 29 November 2026. The supply of the Nano from the box itself and the setup jumper were checked later.

**Result: all tests passed.** The Nano ESP32 can be programmed, moves the servo, reads the door contact, reads the clock over I²C and drives the buzzer and the RGB LED. It blocks every action when its storage cannot be used, and it shows a missing clock.

The sketches and their instructions are in [`terminal/firmware`](../../terminal/firmware/README.md). How the box is built and wired is described in [assembly.md](assembly.md).

## Test setup

| Item | Setup |
|---|---|
| Board | Arduino Nano ESP32 (ABX00083) with headers |
| Tools | Arduino IDE 2.3.11, board package "Arduino ESP32 Boards" 2.0.18-arduino.5, Tools → Pin Numbering "By GPIO number (legacy)" |
| Libraries | ESP32Servo 3.2.1, RTClib 2.1.4, Adafruit BusIO 1.17.4 |
| Sketches | T1 to T5 as in the repository. T6 in the version with the calibrated servo angles; for the error state on 29 November, the next version, which only adds a service command that simulates a storage error. |
| Power | The 5 V / 4 A adapter powers the servo through K1 and K3. The Nano runs from the laptop over USB. A jumper from K4 to a GND pin of the Nano provides the common ground. The USB-C cable of the box stays unplugged, so the Nano never gets power from both sides. |

At that time the sketches printed their messages in German, the return command of T6 was `z` and the service command was `TEST FEHLER`. They have since been translated into English. This document uses the current commands.

## Sketches

| Sketch | What it tests | How |
|---|---|---|
| T1 | RGB LED of the Nano, seen through the light pipe | Shows red, green, blue and orange in turn. |
| T2 | Active buzzer on D3 | Plays one long, two short and three short beeps. |
| T3 | Door contact on D2 | Shows green while the door is closed and red while it is open. |
| T4 | DS3231 clock over I²C | Searches the I²C bus, sets the clock and reads it back. |
| T5 | Servo on D9 | Moves the servo step by step to find the angles for the locked and the released position. |
| T6 | Complete loan flow | Commands from the Serial Monitor: `a` borrow, `r` return, `s` status. Stores the loan state and restores it after a restart. |

## Results

| Check | Expected | Result |
|---|---|---|
| Power | DC jack polarity correct; K1–K3 and K2–K4 between 5.0 and 5.3 V; capacitor stays cool | Pass. +5.3 V at the wires of the DC jack. The other two values were in range but not written down. |
| T1 RGB LED | Red, green, blue and orange through the light pipe | Pass, colours in the right order |
| T2 Buzzer | One long, two short, three short beeps | Pass |
| T3 Door contact | Door closed = green, open = red | Pass after moving the sensor (see [assembly.md](assembly.md#door-contact)). Reports "closed" from a gap of about 2.3 mm at the handle edge, "open" at 5 mm. |
| T4 Clock | Finds 0x68 (and 0x57); keeps the time for one minute without power | Pass |
| T5 Servo | End positions without touching a stop and without humming; the locked latch holds the door | Pass: locked 100°, released 10°; moved slowly and fast several times |
| T6 new board | Reports that the storage is not initialised | Pass (`ESP_ERR_NVS_NOT_FOUND`, 0x1102) |
| T6 initialise, door closed | Stores "no loan", reads it back and locks | Pass |
| T6 borrow (`a`) | Green, one beep, latch released | Pass |
| T6 return (`r`), door open | Rejected: red, two beeps | Pass |
| T6 return (`r`), door closed | Locks, the door stays closed | Pass |
| T6 door pulled while locking | The latch goes back at once, red, two beeps; it locks by itself once the door is closed again | Pass |
| T6 restart (USB unplugged and plugged in again) | Storage OK, latch locked | Pass |
| Return with the door ajar | Gap of 5 mm and 2 mm, door held by hand: rejected, or the latch engages safely | Pass. 5 mm: rejected. 2 mm: the contact already reports "closed", although the door is not fully shut. This is no problem, because below 2 mm the magnetic catch pulls the door shut by itself. |
| T6 error state (`TEST ERROR`) | `a` and `r` rejected with orange and three beeps, the latch does not move; after a restart the saved state is unchanged | Pass |
| Missing clock | SDA and SCL of the clock disconnected, restart: blue | Pass |
| Box on its own power supply | Borrow and return several times with the Nano powered by the box itself, through the USB-C cable from K2 and K4; the Nano does not restart when the servo moves | Pass |
| Setup jumper | Terminal firmware started on the assembled box once with the jumper from D4 to GND and once without: setup mode with the jumper, normal start without it | Pass |

## Known limitations

- The box only knows "door closed" or "door open". A broken door-contact wire looks like an open door. If the box restarts in this state without a loan, it releases the latch so that the door can be closed.
- The box cannot tell whether the device is inside. A return only needs the closed door.
- The servo has no position feedback. The box cannot tell whether the latch really sits in the hook. The prototype is not a protection against burglary.
- In T4 the clock was about one minute behind. T4 sets it to the time at which the sketch was compiled, and compiling, uploading and sending the command took about a minute. The clock itself keeps time well. The terminal firmware sets the clock from the signed time of the backend instead.
- The Nano must never get power from the laptop and from the adapter at the same time. For tests, the USB-C cable of the box stays unplugged.
- These tests use the Serial Monitor. Bluetooth is not part of them; the BLE tests of the terminal firmware are described in its README.

## Remaining checks

| Area | Check |
|---|---|
| Long run | Leave the box powered for several days and compare the clock with the real time. Check how long the backup cell keeps the clock running without power. |
