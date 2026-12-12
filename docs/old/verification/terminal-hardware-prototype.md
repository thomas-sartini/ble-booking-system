# Verification: Terminal hardware prototype

The assembled «Lending Station 01» prototype was brought up with the sketches T1 to T6 in [`terminal/firmware/tests/`](../../terminal/firmware/README.md). Dates of the runs: 2026-11-20, error state and missing clock on 2026-11-29.

**Result: all tests pass.** The Arduino Nano ESP32 can be programmed, controls the servo, reads the door contact, reads the DS3231 clock over I²C and drives the buzzer and the RGB LED. It blocks every action when its storage cannot be used, and it shows a missing clock.

## What was tested

| | |
|---|---|
| Board | Arduino Nano ESP32 (ABX00083) with headers |
| Tools | Arduino IDE 2.3.11, board package «Arduino ESP32 Boards» 2.0.18-arduino.5, Tools → Pin Numbering «By GPIO number (legacy)» |
| Libraries | ESP32Servo 3.2.1, RTClib 2.1.4, Adafruit BusIO 1.17.4 |
| Sketches | T1 to T5 as in the repository. T6 version 14 with the calibrated servo angles on 2026-11-20; version 15, which only adds the service command `TEST FEHLER`, on 2026-11-29. |
| Test setup | The 5 V / 4 A adapter powers the servo through the lever connectors K1 and K3. The Nano runs from the laptop over USB. A jumper from K4 to a GND pin of the Nano gives the common ground. The USB-C cable of the box stays unplugged during the tests, so the Nano never gets power from both sides. |

## Wiring

Pin names are the labels on the Nano. K1 to K6 are three-way lever connectors on the mounting plate.

| Part | Connection |
|---|---|
| 5 V / 4 A adapter | DC jack at the back: + to K1, − to K3. K1 and K2 are bridged (+5 V), K3 and K4 as well (GND). |
| 1000 µF capacitor | + to K2, − to K4 |
| Nano ESP32 | USB-C cable with screw terminal: + to K2, − to K4 |
| MG90S servo | 5 V from K1, GND from K3, signal to D9 (GPIO18) |
| Door contact | D2 with the internal pull-up and GND, each through a lever connector (K6 for D2, K5 for GND). Door closed = LOW. |
| Active buzzer | + to D3, − to GND |
| RGB LED | Built-in LED of the Nano (active LOW), seen through a 5 mm acrylic light pipe in the cover |
| DS3231 clock | VCC to 3V3, GND to GND, SDA to A4, SCL to A5. I²C addresses 0x68 (clock) and 0x57 (EEPROM). Backup cell LIR2032. |

## Results

| Check | Expected | Result |
|---|---|---|
| Power | DC jack polarity correct; K1–K3 and K2–K4 between 5.0 and 5.3 V; capacitor stays cool | pass. +5.3 V at the jack leads; the other two values were in range but not written down. |
| T1 RGB LED | Red, green, blue and orange through the light pipe | pass, colours in the right order |
| T2 Buzzer | One long, two short, three short beeps | pass |
| T3 Door contact | Door closed = green, open = red | pass after moving the sensor (see [Deviations](#deviations-from-the-original-hardware-design)). Reports «closed» from a gap of about 2.3 mm at the handle edge, «open» at 5 mm. |
| T4 Clock | Finds 0x68 (and 0x57); keeps the time for one minute without power | pass |
| T5 Servo | End positions without touching a stop and without humming; the locked latch holds the door | pass: locked 100°, released 10°; moved slowly and fast several times |
| T6 new board | Reports «NICHT INITIALISIERT» | pass (`ESP_ERR_NVS_NOT_FOUND`, 0x1102) |
| T6 `INIT EMPTY`, door closed | Stores «no loan», reads it back and locks | pass |
| T6 `a` | Green, one beep, latch released | pass |
| T6 `z`, door open | Rejected: red, two beeps | pass |
| T6 `z`, door closed | Locks, the door stays closed | pass |
| T6 door pulled while locking | The latch goes back to released at once, red, two beeps; it locks by itself once the door is closed again | pass |
| T6 restart (USB unplugged and replugged) | Storage OK, latch locked | pass |
| Return with the door ajar | 5 mm and 2 mm gap, door held by hand: rejected, or the latch engages safely | pass. 5 mm: rejected (D2 HIGH). 2 mm: the contact already reports «closed», although the door is not fully shut yet. This is no problem, because below 2 mm the magnetic catch pulls the door shut by itself. |
| T6 error state (`TEST FEHLER`, steps in the [README](../../terminal/firmware/README.md#checking-the-error-state)) | `a` and `z` rejected with orange and three beeps, the latch does not move; after a restart the saved state is unchanged | pass |
| Missing clock | SDA and SCL of the clock disconnected, restart: blue | pass |

## Deviations from the original hardware design

The original design is in the report appendix, section «Terminal Hardware Assembly» ([08-appendices.md](../report/chapters/08-appendices.md)). The later build plan added printed feet, a printed light pipe and printed build aids. Board, servo, clock with backup cell, the power concept (adapter, capacitor, USB-C cable with screw terminal), the six lever connectors, the hinges and the magnetic catches are as planned. These points changed:

| Area | Planned | Built | Why |
|---|---|---|---|
| Handle and knob | Printed | Bought handle and knob, fixed with M4 screws | They look of higher quality, and their metal threads do not break if someone knocks against them. |
| Feet | Printed from flexible filament (TPU) | Self-adhesive rubber bumpers | Printed flexible filament can become brittle, and rubber keeps the box from sliding. |
| Light pipe | Printed from transparent filament | Clear acrylic rod, 5 mm | The printed light pipe did not work. |
| Build aids | Printed glue angles, a 170 mm gauge for the divider, 2 mm spacers for the door gap | Glue angles and gauge not made; bought 2 mm wedges instead of the spacers | The box was assembled differently, so the glue angles and the gauge were not needed. |
| Latch guide | A printed guide supports the latch, so that a pull at the locked door does not bend the servo shaft | Removed | In the test the guide touched the closing hook, because the door gaps are not exactly as planned. Making it thinner would be difficult and is not needed: the latch holds the door well enough without it. |
| Mounting plate | Separate printed holders for the components | All electronics on one printed mounting plate, fitted and wired at the table and slid into the box at the end | Simpler cable management, placement and mounting, and the plate can be reused. |
| Divider | Glued like the body | Not glued: it rests on the two rails and can be taken out | Easier maintenance. |
| Door catch | Printed door catch | Redesigned printed closing hook: walls 6 mm thick, no sharp inner corners, flat seats for the washers; fixed with the handle screws | Thin walls and sharp inner corners break in printed plastic. |
| Door contact | At the top of the divider, magnet on the door | Glued under the top panel next to the divider, magnet at the top of the door. Its front face sits about 32.6 mm behind the front edge of the top panel instead of 21.5 mm. The wires are not shortened; the extra length is a loop behind the mounting plate, held by a cable tie. | At the planned place it reported «closed» too early. |
| Servo | End positions adjusted on the prototype | Horn re-seated; 100° locked, 10° released | So that the latch stands upright when released |
| Feedback | Confirmed: green, one short beep. Rejected: red, two short beeps. Technical error: orange, one longer beep. | Confirmed: green, one beep of 0.5 s. Rejected: red, two beeps of 0.2 s. Technical error: orange, three beeps of 0.2 s. Clock missing: blue, no sound. | The rhythm follows contactless card terminals. The active buzzer has one fixed tone, so only the rhythm can differ. |
| Pin numbering | Arduino IDE «By Arduino pin» | «By GPIO number (legacy)» for T5 and T6; pin names unchanged | ESP32Servo passes the pin number to the ESP32-S3 without conversion. With the other setting both sketches stop compiling with a message. |

## Known limitations

- The box only knows «door closed» or «door open». A broken door-contact wire looks like an open door. If the box restarts in this state without a loan, it releases the latch so that the door can be closed.
- The servo has no position feedback. The box cannot tell whether the latch really sits in the hook. The prototype is not a burglary protection.
- The clock is about one minute behind. T4 sets it to the time at which the sketch was compiled, and compiling, uploading and sending `s` took about a minute. The clock itself keeps time well; the offset comes from setting it this way. Tickets are only valid for a few minutes, so the terminal needs an exact way to set the clock before it checks ticket times.
- The Nano must never get power from the laptop and from the adapter at the same time. For tests, the USB-C cable of the box stays unplugged.
- These sketches use the Serial Monitor. Bluetooth is not part of this verification.

## Build documentation

- The interactive 3D model with all build steps, the wiring and every part: <https://thomas-sartini.github.io/ble-booking-system/>. It is the file `index.html` on the branch [`gh-pages`](https://github.com/thomas-sartini/ble-booking-system/tree/gh-pages) and also opens offline in any browser.
- A build handbook in German with 1:1 drilling templates and the print files exists outside the repository.
