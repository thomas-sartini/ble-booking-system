# BLE Advertising and Discovery

This document defines how a door terminal makes itself visible over Bluetooth Low Energy (BLE) and how the mobile app finds it. It ends when the user has selected a terminal. Connecting and proving the terminal's identity are described in the [BLE protocol](protocol.md) and in [BLE security](security.md).

**Core rule:** discovery only finds *candidates*. Anyone can send the same advertisement, so nothing seen during discovery is trusted or grants access.

## Overview

```mermaid
sequenceDiagram
    participant Terminal
    participant App as Mobile app
    actor User

    Note over Terminal: Advertising every 152.5 ms
    User->>App: Start check-in or check-out for a booking
    App->>App: Start scan, filtered by Service UUID
    loop While the scanning screen is open
        Terminal-->>App: Advertisement with Service UUID
        App->>Terminal: Scan request
        Terminal-->>App: Scan response with label
        App->>App: Update list, strongest signal first
    end
    User->>App: Select a terminal
    App->>App: Stop scan
    App->>Terminal: Connect
    Terminal->>Terminal: Stop advertising
```

No backend call is needed for discovery.

## Service UUID

| Name | Value |
|---|---|
| BLE Booking Service UUID | `fd698d10-c5c7-429b-9fb3-18a41dd73998` |

All terminals advertise this UUID, and the same UUID identifies the GATT service after connecting.

The advertisement has no version field: the UUID itself identifies the contract. A change that old apps cannot handle needs a new UUID. Old apps then simply do not see the new terminals, instead of misreading them.

## Advertising data

### Advertising packet

The terminal sends 21 of the 31 bytes allowed for a legacy advertisement:

| Bytes (hex) | Field | Meaning |
|---|---|---|
| `02 01 06` | Flags | Discoverable, BLE only |
| `11 07` | Header | Complete list of 128-bit Service UUIDs |
| `98 39 D7 1D A4 18 B3 9F 9B 42 C7 C5 10 8D 69 FD` | Service UUID | The UUID above, in reversed byte order (see below) |

Nothing else is included: no terminal ID, resource, booking, version or status. The packet is the same for every terminal.

**Why the UUID is reversed.** BLE sends every field longer than one byte in little-endian order, with the least significant byte first. The usual way to write a UUID is the opposite, with the most significant byte first. In the packet, the 16 bytes of the UUID therefore appear in reverse order. The phone APIs (`ParcelUuid` on Android, `CBUUID` on iOS) take the normal UUID string and reverse the bytes themselves. Only the firmware writes the raw bytes.

### Scan response

| Bytes (hex) | Field | Meaning |
|---|---|---|
| `LL 09` | Header | Complete Local Name, `LL` = 1 + length of the label |
| ASCII bytes | Label | For example `Box 01` → `07 09 42 6F 78 20 30 31` |

The label is only a name for the user:

- It is not unique and not trusted. The app never makes decisions based on it.
- It has 1 to 20 printable ASCII characters.
- It is neutral and reveals no person, room or equipment, for example `Box 01`.
- The admin sets it while provisioning the terminal over USB. It cannot be changed over BLE. Without a label, the terminal uses `Lending Station`.

## Terminal behaviour

| Situation | Behaviour |
|---|---|
| Start | The terminal advertises once it is provisioned. In setup mode it does not advertise. |
| Advertising | Connectable legacy advertising every 152.5 ms, with a transmit power of −24 dBm |
| A phone connects | The terminal stops advertising and accepts only this phone. A second connection is refused. |
| The phone disconnects | The terminal advertises again at once. |
| Advertising fails to start | The terminal tries again after 2 seconds. |
| The transmit power cannot be set | The terminal does not advertise at all. |

**Advertising interval.** A shorter interval lets phones find the terminal faster, a longer one keeps the radio channel freer. The firmware allows 100 to 250 ms and uses 152.5 ms, one of the intervals that Apple's accessory design guidelines recommend because iPhones find such devices quickly. BLE counts the interval in steps of 0.625 ms, so the firmware sets 244 steps (244 × 0.625 ms = 152.5 ms).

**Low transmit power.** −24 dBm is the lowest level of the ESP32-S3. Mainly phones close to the terminal see it. This is not a sharp limit, and it does not change the advertising bytes.

**Blocked terminal.** While a phone is connected, no other phone can find the terminal. The terminal therefore ends a connection after 15 seconds without a message, and after 60 seconds in any case.

Code: [`ble_link.cpp`](../../../terminal/firmware/booking_terminal/src/ble/ble_link.cpp), [`ble_config.h`](../../../terminal/firmware/booking_terminal/src/config/ble_config.h)

## App behaviour

The app scans only while the user is looking for a terminal. Android and iOS follow the same rules:

1. **Start** the scan when the scanning screen opens, and **stop** it when the user selects a terminal or leaves the screen. The app never scans in the background.
2. **Filter by the Service UUID** in the scan request, so the operating system reports only terminals.
3. **Show one entry per device.** Each new advertisement updates its signal strength. Some advertisements arrive without the label, so the last known label is kept.
4. **Remove a terminal** that has not been seen for 6 seconds.
5. **Sort by signal strength**, strongest first. The signal strength is only a hint for the nearest terminal, not a distance.
6. **Show the label**, or a neutral fallback if there is none.
7. **Refresh the signal** of the selected terminal on request with a short scan of up to 5 seconds. If no advertisement arrives, the app shows that the signal was not detected.
8. **Explain every problem:** Bluetooth off, permission missing or denied, Bluetooth not supported, or scan failed.

The device handle that the phone reports (an address on Android, a random identifier on iOS) is used only to keep the list and to connect. It is never treated as a terminal ID.

| | Android | iOS |
|---|---|---|
| Permissions | `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`; up to Android 11 the location permission and location services | Bluetooth permission |
| Scan | `BluetoothLeScanner` with a `ScanFilter` on the UUID, low-latency mode | `CBCentralManager` with the UUID, duplicates allowed so that the signal stays current |
| Code | [`ble/scanning`](../../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/ble/scanning) | [`BLE/Scanning`](../../../mobile/iosApp/iosApp/BLE/Scanning) |

## Identifying the terminal

The advertisement does not say which terminal it is. Two terminals in the same room look the same, apart from their label and signal strength. The user picks one, and the app checks it after connecting:

1. The TLS handshake succeeds only with the public key that the backend issued with the ticket for this terminal. See [BLE security](security.md).
2. The first message confirms the terminal and resource IDs. See [BLE protocol](protocol.md).

If the user picked the wrong terminal, the connection fails before the app sends a ticket or a signature.

## Security and privacy

Discovery protects nothing by itself. The weaknesses below are accepted because the checks happen after connecting.

| Weakness | Effect | Handling |
|---|---|---|
| A fake device sends the same advertisement | It appears in the list | The app checks the terminal's key before sending anything. |
| The advertisement and the address are public | Terminals can be counted and located | No IDs in the advertisement, neutral labels, the address is never an identifier |
| An attacker connects and stays connected | Nobody else can find the terminal | The terminal ends idle connections after 15 seconds and every connection after 60 seconds. |
| Many fake advertisements | Long list | Sorting by signal strength and removing devices no longer seen |
| Jamming the radio | No terminal is found | Cannot be prevented. The app shows that no terminal was found. |

## Limitations

- Two terminals in the same room can only be told apart by label and signal strength. Choosing the wrong one makes the connection fail.
- A terminal connected to another phone is invisible until that connection ends.
- The signal strength depends on the phone model, its position and obstacles.
- A terminal that was taken out of service or stolen still advertises, and discovery cannot exclude it. No new check-in is possible there, because the backend issues no tickets for a terminal that is not active.
