# Terminal BLE advertising

Firmware for the Arduino Nano ESP32 terminal that makes it discoverable by the mobile app.
The terminal advertises the shared BLE Booking Service UUID and sends a display label in
the Scan Response, as defined in the
[BLE Advertising and Discovery](../../docs/ble-advertising-and-discovery.md) contract
(sections 5 and 6).

The firmware does **not** contain a GATT service, access control, door control, LED or buzzer
feedback, or backend communication. A phone can connect, but it finds no project service yet.

## Files

| File | Content |
|---|---|
| `ble-advertising.ino` | `setup()` and `loop()`: starts the serial console and the advertising module |
| `ble_config.h` | All discovery constants: Service UUID, Local Name, advertising interval, retry delay |
| `ble_advertising.h` | Interface and states of the advertising module |
| `ble_advertising.cpp` | Builds the advertising bytes, starts advertising, retries and restarts it |

To change the Service UUID or the Local Name, edit `ble_config.h` and flash the firmware again.
The Service UUID must stay identical to the contract and to the mobile apps.

## Toolchain

| Item | Value |
|---|---|
| Board | Arduino Nano ESP32 (ESP32-S3) |
| Board package | `arduino:esp32` version `2.0.18-arduino.5` |
| FQBN | `arduino:esp32:nano_nora` |
| BLE library | `BLE` (Bluedroid) included in the board package; no extra library needed |

The firmware stack and BLE library for the terminal have not been formally selected yet.
This firmware uses the BLE library included in the board package and will be adapted if the
team selects a different stack.

## Build and flash

### Arduino IDE

1. Install the board package **Arduino ESP32 Boards** (`arduino:esp32`) version `2.0.18-arduino.5`
   in the Boards Manager.
2. Open `terminal/ble-advertising/ble-advertising.ino`. The other files open as tabs.
3. Select **Tools > Board > Arduino ESP32 Boards > Arduino Nano ESP32** and the board's port.
4. Click **Upload**.
5. Open **Tools > Serial Monitor** at **115200 baud**.

### arduino-cli

Run from the repository root:

```sh
arduino-cli core install arduino:esp32@2.0.18-arduino.5
arduino-cli compile --fqbn arduino:esp32:nano_nora terminal/ble-advertising
arduino-cli board list
arduino-cli upload -p <PORT> --fqbn arduino:esp32:nano_nora terminal/ble-advertising
arduino-cli monitor -p <PORT> --config baudrate=115200
```

Replace `<PORT>` with the port shown by `arduino-cli board list`, e.g. `COM5` on Windows.
If the upload does not find the board, double-press its reset button to enter bootloader mode
and upload again.

The board prints over its native USB port. After a reset it waits up to 2 s for a Serial Monitor;
without a computer it starts advertising after that time.

## Advertising content

The firmware builds the advertising bytes itself, so the BLE stack adds no other fields.

| Packet | Bytes (hex) |
|---|---|
| Advertising data (21 bytes) | `02 01 06 11 07 98 39 D7 1D A4 18 B3 9F 9B 42 C7 C5 10 8D 69 FD` |
| Scan Response (8 bytes, Local Name `Box 01`) | `07 09 42 6F 78 20 30 31` |

| Parameter | Value |
|---|---|
| Advertising type | Connectable, scannable, undirected legacy advertising (`ADV_IND`) |
| Interval | 152.5 ms (244 × 0.625 ms) on all three advertising channels |
| TX power | Default of the board package |
| Address | Fixed public address of the board; it is not an identifier |

## Behavior

Every state change is logged on the serial console with the prefix `[ble-adv]`.
The output contains no keys, tickets or other secrets.

| Situation | Behavior |
|---|---|
| Startup | Prints the Service UUID, the Local Name and both packets in hex, starts the BLE stack and starts advertising. |
| Advertising | Prints `Advertising every 152.5 ms. Terminal is discoverable.` |
| Phone connects | Prints `Phone connected. Advertising stopped.` The controller stops advertising, so no second phone can connect. |
| Phone disconnects | Prints the disconnect reason and restarts advertising immediately. |
| Advertising start fails | Prints `ERROR: <step> failed (code <n>). Retrying in 2000 ms.` and retries. A step without confirmation from the stack within 1 s counts as failed. |
| BLE stack cannot start | Prints `ERROR: BLE stack could not be started. Reset the terminal.` and stops. |
| Invalid `ble_config.h` value | Prints an error naming the constant and stops. Fix the value and flash again. |

Expected log after a normal start:

```text
[ble-adv] Starting BLE advertising.
[ble-adv] Service UUID: fd698d10-c5c7-429b-9fb3-18a41dd73998
[ble-adv] Local Name:   Box 01
[ble-adv] Advertising data (21 bytes): 02 01 06 11 07 98 39 D7 1D A4 18 B3 9F 9B 42 C7 C5 10 8D 69 FD
[ble-adv] Scan Response (8 bytes): 07 09 42 6F 78 20 30 31
[ble-adv] State: NotStarted -> Configuring
[ble-adv] State: Configuring -> Starting
[ble-adv] Advertising every 152.5 ms. Terminal is discoverable.
[ble-adv] State: Starting -> Advertising
```

## Check with a BLE scanner

Use a standard BLE scanner app on a phone, e.g. nRF Connect:

1. Flash the firmware and check the startup log above.
2. Scan and find the device named `Box 01`.
3. Compare its raw advertising data and Scan Response with the table in
   [Advertising content](#advertising-content).
4. Check that the advertised service is `fd698d10-c5c7-429b-9fb3-18a41dd73998`.
5. Connect: the log shows `Phone connected` and the device disappears from other scanners.
6. Disconnect: the log shows `Phone disconnected` and the device is visible again.

## Open points

- **GATT service:** the project service, its characteristics and the idle-connection timeout
  (contract section 6) are added together with the GATT service.
- **LED and buzzer feedback:** errors are only reported on the serial console. Feedback through
  the LED and buzzer follows once the hardware interfaces are validated.
- **Firmware stack:** see [Toolchain](#toolchain).
- **BLE stack failure:** if the BLE stack cannot start, the terminal needs a reset; it does not
  retry by itself.
