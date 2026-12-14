# Hardware Selection

The door terminal of the prototype is a small wooden lending box called "Lending Station 01". It keeps one device behind a door that a servo locks and releases. An Arduino Nano ESP32 controls the box and talks to the mobile app over Bluetooth Low Energy (BLE).

This document explains what the hardware has to do, which boards we compared and which setup we chose. How the box is built is in [assembly.md](assembly.md), parts and prices are in [purchases.md](purchases.md), and the programming setup is in [firmware-stack.md](firmware-stack.md).

## Requirements

The terminal has no network connection. It decides on the spot whether a phone may open the box, and it keeps every check-in and check-out until a phone takes the record to the backend ([FR-05.01, FR-05.03 and FR-05.04](../project/requirements.md)). For the hardware this means:

| Need | What the hardware has to do |
|---|---|
| BLE | Exchange tickets, device proofs and receipts with the phone over an encrypted connection. |
| Local storage | Keep keys, settings, the loan state and receipts that are not yet uploaded, also after a restart. |
| Time | Know the current time without a network, so that it can check whether a ticket is still valid. |
| Lock and door | Move a latch and detect whether the door is closed. |
| Feedback | Show the result of an action with light and sound. |
| Development | A documented board with examples, because nobody in the team had programmed hardware before. |
| Size and cost | Fit into a compact box. The complete prototype has a budget of CHF 200. |

## Compared boards

All four boards support BLE and Wi-Fi. We compared their size, connections, price and delivery time. The prices refer to the offers we looked at when we ordered in October 2026.

| Board | Main specifications | Fit for the prototype |
|---|---|---|
| [Arduino Nano ESP32 with headers](https://store.arduino.cc/products/nano-esp32-with-headers) | ESP32-S3, 16 MB flash, 8 MB PSRAM, USB-C, 45 × 18 mm | Small, enough pins for our parts, headers already fitted. CHF 19.50 at Galaxus. |
| [ESP32-S3-DevKitC-1-N8R8](https://docs.espressif.com/projects/esp-dev-kits/en/latest/esp32s3/esp32-s3-devkitc-1/user_guide_v1.1.html) | ESP32-S3, 8 MB flash, 8 MB PSRAM, more free pins | Covers the same functions but needs more space. The offer cost about twice as much as the Nano and would have arrived about a week and a half later. |
| [M5Stack Atom Lite](https://docs.m5stack.com/en/core/Atom-Lite) | ESP32-PICO-D4, 4 MB flash, USB-C, 24 × 24 mm with case | Very compact, with its own case and RGB LED, but fewer free pins than the Nano, which leaves little room for our parts. |
| [Raspberry Pi Zero 2 W](https://www.raspberrypi.com/products/raspberry-pi-zero-2-w/) | 1 GHz quad core, 512 MB RAM, microSD, 65 × 30 mm | Linux and Python, but we would also have to set up and maintain an operating system on a microSD card. |

## Decision

We chose the **Arduino Nano ESP32 (ABX00083) with fitted headers**. It covers all requirements on a small board. Compared with the DevKit, the lower price and the earlier delivery mattered more to us than additional pins. With the headers already fitted, we did not have to solder. Arduino's [Nano ESP32 documentation](https://docs.arduino.cc/hardware/nano-esp32/) and Espressif's [Arduino-ESP32 documentation](https://docs.espressif.com/projects/arduino-esp32/en/latest/getting_started.html) cover the setup.

## Selected setup

For the other parts we did not compare several products in detail. We chose common modules with Arduino libraries and examples, and parts that work without soldering.

| Part | Choice | Reason |
|---|---|---|
| Controller | Arduino Nano ESP32 on a mini breadboard (170 contacts) | See above. The breadboard holds the Nano and takes the signal wires. |
| Latch | MG90S micro servo with metal gears | Turns the printed latch. Its metal gears are sturdier than the plastic gears of the similar SG90. |
| Door | Magnetic door contact (reed switch) | Closes when the magnet on the door is near. One input pin with the internal pull-up is enough. |
| Clock | DS3231 module with a rechargeable LIR2032 backup cell | Keeps the time without power and without a network. Supplied with 3.3 V, so that its I²C signals match the Nano. |
| Light | Built-in RGB LED of the Nano | No extra wiring. A clear acrylic rod carries the light to the front of the box. |
| Sound | Active buzzer | Beeps as soon as it gets voltage, so one pin switches it on and off. |
| Power | 5 V / 4 A plug-in adapter with a DC jack | One supply for the whole box. The servo takes its current directly from the adapter, not through the Nano. |
| Nano supply | USB-C cable with screw terminals (DFRobot FIT0993) | Feeds the 5 V from the adapter into the USB-C socket of the Nano, without soldering. |
| Buffer | 1000 µF / 25 V electrolytic capacitor | Supplies the short current peak when the servo starts, so that the voltage does not drop. |
| Wiring | Six three-way lever connectors, jumper wires | Everything is plugged in or clamped. |

The box uses the pins D2 (door contact), D3 (buzzer), D9 (servo), A4 and A5 (clock), and D4 for the setup jumper of the terminal firmware. None of them is a strapping pin of the ESP32-S3, and D0 and D1 stay free for serial communication. The other pins remain free for extensions.

## Result

The selection worked for the prototype: all bring-up tests on the assembled box passed ([bring-up-tests.md](bring-up-tests.md)).
