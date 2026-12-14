# Firmware Stack

The terminal firmware runs on the Arduino Nano ESP32 ([selection.md](selection.md)). This document compares the ways to program the board, explains our choice and lists the tools and library versions we use. Build and flash steps are in the [firmware README](../../terminal/firmware/README.md).

## Requirements

The firmware drives the servo, reads the door contact, reads the DS3231 clock over I²C and controls the buzzer and the RGB LED. It keeps the loan state and its records in flash memory across a restart. Over BLE it advertises the terminal and runs the access protocol with the app ([protocol.md](../specs/ble/protocol.md)).

Nobody in the team had programmed hardware before, and not everyone knew C or C++. We therefore needed a setup that works without much learning effort.

## Compared options

We compared three ways to program the board: the Arduino framework, Espressif's [ESP-IDF](https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/get-started/index.html) and [MicroPython](https://www.micropython.org/download/ARDUINO_NANO_ESP32). The criteria:

1. **Official support and examples:** official support for the Nano ESP32 and examples for our parts.
2. **Learning effort:** how much we had to learn to program the hardware with it.
3. **Libraries for our parts:** servo, clock and stored state.
4. **BLE support:** advertising, a GATT service with notifications and connection handling.

We gave official support and learning effort the most weight, because none of us had programmed hardware before. Each criterion is rated from 0 to 10. For the learning effort, a higher rating means less to learn. The weighted value is in brackets.

| Criterion | Weight | Arduino framework | ESP-IDF | MicroPython |
|---|---|---|---|---|
| Official support and examples | 30% | 10 (3.0) | 5 (1.5) | 7 (2.1) |
| Learning effort | 30% | 8 (2.4) | 3 (0.9) | 8 (2.4) |
| Libraries for our parts | 20% | 10 (2.0) | 7 (1.4) | 6 (1.2) |
| BLE support | 20% | 8 (1.6) | 10 (2.0) | 7 (1.4) |
| **Total** | **100%** | **9.0** | 5.8 | 7.1 |

- **Arduino framework:** the default way to program the board, with its own board package, ready libraries for our parts and Nano ESP32 tutorials for all of them on [Newbiely](https://newbiely.com/tutorials/arduino-nano-esp32/arduino-nano-esp32-servo-motor). Less control over BLE than ESP-IDF.
- **MicroPython:** [officially supported](https://docs.arduino.cc/micropython/basics/board-installation) on the Nano ESP32, with a simple hardware interface, stored values through the [esp32 module](https://docs.micropython.org/en/latest/library/esp32.html) and BLE through [aioble](https://github.com/micropython/micropython-lib/blob/master/micropython/bluetooth/aioble/README.md). The examples for our parts are for other ESP32 boards, and the DS3231 needs a community driver.
- **ESP-IDF:** the most control over BLE and official examples, such as [servo control](https://github.com/espressif/esp-idf/tree/master/examples/peripherals/mcpwm/mcpwm_servo_control). Flashing the Nano ESP32 needs [bootloader mode](https://support.arduino.cc/hc/en-us/articles/9625819325212-About-the-B1-and-B0-pins-on-the-Nano-ESP32), and peripherals, FreeRTOS and the build system are set up by hand. The DS3231 needs a community component.

The weights hardly matter: the Arduino framework is never rated lower than MicroPython, and ESP-IDF would only come first if BLE alone counted for more than 60%.

## Decision

**C++ with the Arduino framework.** We build and upload with the Arduino IDE 2 or with arduino-cli and use the Serial Monitor for tests and setup.

| Item | Version or setting |
|---|---|
| IDE | Arduino IDE 2 (the bring-up tests ran on 2.3.11), arduino-cli for builds with extra flags |
| Board package | "Arduino ESP32 Boards" (`arduino:esp32`) 2.0.18-arduino.5 |
| Board | Arduino Nano ESP32, FQBN `arduino:esp32:nano_nora` |
| Partition scheme | Default ("With FAT partition"). The records are stored with LittleFS in its `ffat` partition. |
| Serial Monitor | 115200 baud, line ending "New Line" |

| Library | Version | Used by | Purpose |
|---|---|---|---|
| NimBLE-Arduino | 2.6.0, built with L2CAP channels enabled | Terminal firmware | Advertising, GATT and the L2CAP channel |
| mbedTLS (part of the board package) | 2.28.7 | Terminal firmware | TLS 1.2 and P-256 signatures |
| ArduinoJson | 7.4.3 | Terminal firmware | JSON messages |
| RTClib with Adafruit BusIO | 2.1.4 and 1.17.4 | Terminal firmware, T4, T6 | DS3231 clock |
| ESP32Servo | 3.2.1 | Test sketches T5 and T6 | Servo |
| NVS and LittleFS (part of the board package) | – | Terminal firmware, T6 | Stored state and records |

The terminal firmware drives the servo with an LEDC channel of the ESP32 instead of ESP32Servo, so it works with either "Pin Numbering" setting in the IDE. The test sketches T5 and T6 still need Tools → Pin Numbering → "By GPIO number (legacy)" and stop compiling with a message otherwise.

## How the choice held up

The prototype confirmed the Arduino framework: the bring-up sketches run on the assembled box ([bring-up-tests.md](bring-up-tests.md)), and the terminal firmware uses the same board package.

One part changed: the BLE library. The first advertising firmware used the Bluedroid `BLE` library that comes with the board package. The access protocol later moved to an L2CAP channel with TLS, and the Bluedroid library has no interface for these channels. The terminal firmware therefore uses NimBLE-Arduino. We had already listed it as the fallback in case Bluedroid became too large. In the end it was the missing L2CAP support that decided.

The board package also sets a limit for TLS. Its mbedTLS 2.28 has no TLS 1.3 server, so the terminal uses the TLS 1.2 profile of the protocol. The apps have to use the same profile.

## Remaining risks

- **Board package fixed at 2.0.18-arduino.5.** Espressif's esp32 package 3.x has not been tried. Among other changes, its LEDC functions are different, and the servo code uses them.
- **Manual change in NimBLE-Arduino.** L2CAP channels are off by default. With arduino-cli the build sets them with a flag. In the Arduino IDE, `CONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM` has to be changed to 1 in the library's `nimconfig.h`, and a library update undoes this change. The firmware then stops the build with an error.
- **Waiting for BLE credits.** NimBLE-Arduino 2.6.0 waits without a time limit when the phone has used up its credits. If the phone disconnects at that moment, the terminal hangs until it is reset. The terminal sends little data, so this is rare.
- **No flash encryption and no Secure Boot.** Keys and records in flash are not encrypted. Someone with physical access to the board could read them or flash other firmware. This is acceptable for the prototype, not for real use.
