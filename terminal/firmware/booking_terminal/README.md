# Booking terminal firmware

Firmware for the Arduino Nano ESP32 inside a lending box. It implements the terminal side of
the [BLE Access Protocol, contract v4](../../../docs/api/ble-protocol.md):

- discovery as defined in [BLE Advertising and Discovery](../../../docs/ble-advertising-and-discovery.md),
- an L2CAP channel with TLS 1.2 and JSON messages,
- check-in, check-out and query with signed receipts, the latch rules, and the sync of receipts
  and updates through the phones,
- setup mode and provisioning over USB.

This README covers building, flashing, provisioning and testing. **How the code works** is in
[terminal/CODE-DOCUMENTATION.md](../../CODE-DOCUMENTATION.md).

## Contents

- [Toolchain](#toolchain)
- [Build and flash](#build-and-flash)
- [Setup mode and provisioning](#setup-mode-and-provisioning)
- [Serial log](#serial-log)
- [Advertising content](#advertising-content)
- [Tests](#tests)
- [Check with a BLE scanner](#check-with-a-ble-scanner)
- [Open points](#open-points)

## Toolchain

| Item | Value |
|---|---|
| Board | Arduino Nano ESP32 (ESP32-S3) |
| Board package | `arduino:esp32` version `2.0.18-arduino.5` |
| FQBN | `arduino:esp32:nano_nora` (default partition scheme, see below) |
| BLE library | `NimBLE-Arduino` 2.6.0, built with L2CAP CoC (see [Build and flash](#build-and-flash)) |
| Other libraries | `ArduinoJson` 7.4.3, `RTClib` 2.1.4 (needs `Adafruit BusIO`, 1.17.4 tested) |
| TLS | mbedTLS 2.28.7 of the board package |

The Bluedroid `BLE` library of the board package has no API for L2CAP credit-based channels,
which protocol v4 needs, so the terminal uses NimBLE-Arduino. mbedTLS 2.28 has no TLS 1.3 server
and no RFC 9266 exporter, so the terminal uses the TLS 1.2 compatibility profile and the proof
mode `NO_EXPORTER` (protocol sections 8.1 and 8.3). The apps must be configured the same way.

## Build and flash

**Partition scheme.** The records live on LittleFS in the data partition `ffat` of the default
partition scheme (9.4 MB). Keep the default scheme: the upload over DFU writes only the app,
never the partition table, so another scheme selected in the IDE or the FQBN does not reach the
board. If the partition is missing, the terminal prints
`[access] ERROR: LittleFS could not be mounted ...` and refuses every check-in. On the first
start LittleFS formats the partition; a partition whose file system cannot be mounted is
formatted too, which loses the records on it.

**L2CAP flag.** NimBLE-Arduino builds L2CAP credit-based channels only if
`CONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM` is at least 1; its default is 0. The firmware stops the
build with an error if it is missing. Set it to 1 for the C and the C++ compiler, as in the
commands below.

### Arduino IDE

1. Install the board package **Arduino ESP32 Boards** (`arduino:esp32`) version `2.0.18-arduino.5`
   in the Boards Manager, and the libraries **NimBLE-Arduino** (2.6.0), **ArduinoJson** and
   **RTClib** (with its dependencies) in the Library Manager.
   The IDE has no field for build flags: in the installed library, edit `src/nimconfig.h` and
   change `#define CONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM 0` to `1`.
2. Open `terminal/firmware/booking_terminal/booking_terminal.ino`. The modules in `src/` are
   compiled with it.
3. Select **Tools > Board > Arduino ESP32 Boards > Arduino Nano ESP32** and the board's port.
   Leave **Tools > Partition Scheme** at its default (**With FAT partition**).
4. Click **Upload**.
5. Open **Tools > Serial Monitor** at **115200 baud**.

### arduino-cli

Run from the repository root:

```sh
arduino-cli core install arduino:esp32@2.0.18-arduino.5
arduino-cli lib install NimBLE-Arduino@2.6.0 ArduinoJson@7.4.3 RTClib@2.1.4
arduino-cli compile --fqbn arduino:esp32:nano_nora --build-path build/terminal \
  --build-property "compiler.cpp.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" \
  --build-property "compiler.c.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" \
  terminal/firmware/booking_terminal
arduino-cli board list
arduino-cli upload -p <PORT> --fqbn arduino:esp32:nano_nora --input-dir build/terminal terminal/firmware/booking_terminal
arduino-cli monitor -p <PORT> --config baudrate=115200
```

In Windows PowerShell, continue a line with a backtick instead of a backslash:

```powershell
arduino-cli compile --fqbn arduino:esp32:nano_nora --build-path build/terminal `
  --build-property "compiler.cpp.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" `
  --build-property "compiler.c.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" `
  terminal/firmware/booking_terminal
arduino-cli upload -p <PORT> --fqbn arduino:esp32:nano_nora --input-dir build/terminal terminal/firmware/booking_terminal
arduino-cli monitor -p <PORT> --config baudrate=115200
```

Replace `<PORT>` with the port shown by `arduino-cli board list`, e.g. `COM5` on Windows.
Upload with `--input-dir` from the same build path, so that exactly the build with the flags
above is flashed. A development build (see [Tests](#tests)) adds its define to the same
`compiler.cpp.extra_flags` value, separated by a space.
If the upload does not find the board, double-press its reset button to enter bootloader mode
and upload again.

On Windows, an upload that fails with `Cannot open DFU device 2341:0070 ... LIBUSB_ERROR_NOT_FOUND`
means that the DFU driver is missing (**Arduino DFU** shows an error in the Device Manager).
Install the driver from the board package once, in a Command Prompt opened as administrator:

```bat
pnputil /add-driver "%LOCALAPPDATA%\Arduino15\packages\arduino\hardware\esp32\2.0.18-arduino.5\drivers\nanoesp32.inf" /install
```

The board prints over its native USB port. After a reset it waits up to 2 s for a Serial Monitor;
without a computer it continues after that time and, if provisioned, starts advertising.

To change the Service UUID, edit `src/config/ble_config.h` and flash the firmware again. It must
stay identical to the contract and to the mobile apps. The label (Local Name) is set during
provisioning.

## Setup mode and provisioning

Setup mode is selected at boot with a **jumper wire from D4 to GND** (protocol section 10.9). D4 is
the pin label printed on the Nano (GPIO 7); the firmware uses the internal pull-up, so without the
jumper the terminal boots normally. The pin is only read at boot.

In setup mode the LED is steady blue and the terminal does not advertise. The BLE stack still runs,
because the hardware random number generator delivers true random numbers only while the radio
is on (protocol section 4).

Provisioning (protocol section 15.1):

1. Set the jumper, connect USB and restart the terminal. The log shows `[setup] SETUP MODE`.
2. Send `{"cmd":"keygen"}` and copy `publicKey`.
3. Register the terminal in the web admin with this key and copy the provisioning bundle.
4. Send `{"cmd":"provision","bundle":{…},"label":"Box 01"}` within a few minutes: the bundle time
   sets the clock, and the terminal creates its TLS certificate.
5. Remove the jumper and restart. The terminal advertises with its label.

Commands are one JSON object per line at 115200 baud (e.g. in the Serial Monitor with
"Newline" as line ending); each gets one JSON line as answer. Log lines start with `[`.

| Command | Allowed | Answer |
|---|---|---|
| `{"cmd":"status"}` | always | `provisioned`, `tid`, `rid`, `label`, `lastEvent`, `ack`, `unacked`, `clock`, `fw`, `proto`, `setupMode` and `certificate` |
| `{"cmd":"keygen"}` | setup mode, not provisioned | `{"publicKey":"<b64u>"}`; again the same key if one exists |
| `{"cmd":"provision","bundle":{…},"label":"…"}` | setup mode; when provisioned only for the same `terminalId` | `{"ok":true}`; the label is optional and otherwise stays |
| `{"cmd":"factoryReset","confirm":"ERASE"}` | setup mode | `{"ok":true}`; erases the records (loan, events, receipts), then all terminal data in NVS (key, certificate, configuration, clock and update state) |

In `status`, `lastEvent` is the number of the newest event, `ack` the newest event the backend has
acknowledged through a signed `UPDATE`, and `unacked` the number of receipts still waiting for
upload. `clock` is `TRUSTED` after provisioning, and after a restart only if the DS3231 kept running
and does not run behind the last seen time.

Every refused command answers `{"ok":false,"error":"<code>"}`:

| Code | Meaning |
|---|---|
| `BAD_JSON`, `LINE_TOO_LONG`, `UNKNOWN_COMMAND` | The line is no JSON object, longer than 1024 characters or has no known `cmd` |
| `SETUP_MODE_REQUIRED` | `keygen`, `provision` or `factoryReset` without the setup jumper |
| `ALREADY_PROVISIONED` | `keygen` on a provisioned terminal: run `factoryReset` first |
| `RNG_UNAVAILABLE`, `KEYGEN_FAILED` | The BLE stack is not running or mbedTLS failed: restart |
| `NO_IDENTITY_KEY` | `provision` before `keygen` |
| `BAD_BUNDLE`, `BAD_TERMINAL_ID`, `BAD_RESOURCE_ID`, `BAD_TIME` | The bundle or one of its fields is missing or invalid; IDs are integers ≥ 1, the time is an integer between 2026 and 2099 |
| `BAD_BACKEND_KEYS`, `BAD_KID`, `DUPLICATE_KID`, `BAD_PUBLIC_KEY` | `backendKeys` needs 1 or 2 entries with a `kid` of `[a-z0-9-]{1,32}` and a public key on P-256 |
| `BAD_LABEL` | The label is not plain ASCII with 1 to 20 characters |
| `OTHER_TERMINAL` | The terminal is provisioned for another `terminalId`: run `factoryReset` first |
| `CERTIFICATE_FAILED` | The TLS certificate could not be created or did not pass its own check; nothing was stored |
| `CLOCK_UNAVAILABLE` | The DS3231 does not answer or could not be set; nothing was stored |
| `STORAGE_FAILED`, `CONFIRM_REQUIRED` | NVS could not be written; `factoryReset` without `"confirm":"ERASE"` |

Every `provision` creates a new TLS certificate for the existing identity key (same key, new
serial and validity). A terminal provisioned with an older firmware has no certificate and must be
provisioned again. **NVS is not encrypted in the prototype** (protocol section 10.8): someone who
opens the box can read the identity key over USB. No answer and no log line contains the private
key.

## Serial log

Every state change is logged on the serial console. The prefix names the part of the firmware:

| Prefix | Part |
|---|---|
| `[setup]` | setup mode, USB commands, storage, identity |
| `[ble-link]` | advertising, connection, L2CAP channel |
| `[ble-diag]` | link diagnostics (only with `ble_config::kLinkDiagnostics`) |
| `[ble-session]` | TLS and session states, time limits, errors sent |
| `[access]` | records, latch, check-ins and check-outs, rejections |

Message contents are never logged. The output contains no keys, tickets or other secrets.

With `kLinkDiagnostics` (in `src/config/ble_config.h`, on by default) the session lines carry a
`t=<ms>` timestamp and the link prints NimBLE events and the uptime, reset reason and free heap
at each connection. Set it to `false` for a quiet log.

| Situation | Log |
|---|---|
| Startup | `[ble-link] Ready: service …, LE_PSM 0x0080 (characteristic …), CoC MTU 512, label "…".`, then `[ble-link] Advertising.` A failed start is retried every 2 s. |
| Not provisioned | `[setup] Not provisioned: no BLE access. ...`; BLE does not start, only `status` is answered. |
| Identity key, configuration or certificate unusable | `[setup] ERROR: …` (e.g. `no TLS certificate. Provision the terminal again.`); BLE does not start. |
| Setup mode | `[setup] SETUP MODE: BLE is off. ...`, LED steady blue. |
| NVS or DS3231 missing | `[setup] ERROR: NVS could not be opened.` or `[setup] ERROR: DS3231 clock not found.`; the terminal continues, the clock stays `UNTRUSTED`, provisioning fails. |
| TX power cannot be set | `[ble-link] ERROR: TX power could not be set to -24 dBm. No advertising. Reset the terminal.` |
| Phone connects | `[ble-link] Phone connected. Advertising stopped.` and `[ble-session] State: Idle -> AwaitChannel`. |
| Channel and TLS | `[ble-link] L2CAP channel opened.`, then `AwaitChannel -> TlsHandshake`, `TlsHandshake -> AwaitHello` and `AwaitHello -> Ready`. A failed handshake prints `TLS handshake failed (mbedTLS error -0x….)`. |
| Check-in or check-out | `[access] CHECK_IN booking 42, event 7: latch released.` (or `CHECK_OUT … latch locked.`); a retry prints `… repeated: saved receipt, latch not moved.` |
| Rejection | `[access] Rejected: <code>` |
| Session ends | `[ble-session] Disconnecting: <reason>.` (e.g. `no HELLO within 5 s`, `idle for 15 s`) or `Sent ERROR <code>.` |
| Rate limit reached | `[ble-session] Rate limit: 5 errors within 60 s, blocking for 60 s.` |
| Phone disconnects | `[ble-link] Phone disconnected.`; advertising starts again once the session has ended. |

## Advertising content

The firmware builds the advertising bytes itself, so the BLE stack adds no other fields.

| Packet | Bytes (hex) |
|---|---|
| Advertising data (21 bytes) | `02 01 06 11 07 98 39 D7 1D A4 18 B3 9F 9B 42 C7 C5 10 8D 69 FD` |
| Scan Response (8 bytes, label `Box 01` from provisioning) | `07 09 42 6F 78 20 30 31` |
| Scan Response (17 bytes, factory default `Lending Station`) | `10 09 4C 65 6E 64 69 6E 67 20 53 74 61 74 69 6F 6E` |

The Scan Response is `<1 + length> 09 <label in ASCII>`. The factory default is only used by the
development build: a terminal that is not provisioned does not advertise.

| Parameter | Value |
|---|---|
| Advertising type | Connectable, scannable, undirected legacy advertising (`ADV_IND`) |
| Interval | 152.5 ms (244 × 0.625 ms) on all three advertising channels |
| TX power | −24 dBm, the lowest level of the ESP32-S3, for advertising and connections |
| Address | Fixed public address of the board; it is not an identifier |

The team chose −24 dBm on 2026-11-20 so that mainly phones close to the terminal see it.
It reduces the range but sets no sharp limit; the app decides the distance by RSSI
(contract section 6).

## Tests

### Host tests

The host tests compile the hardware-independent modules on a PC and check them, including the
shared vectors in `docs/api/ble-test-vectors.json` where they apply to v4 (keys, tickets,
updates, proofs, receipts). An mbedTLS client plays the app: it runs the TLS 1.2 handshake in
pieces down to 5 bytes, pins the terminal key and exchanges messages. The tests cover the
cryptography, the certificate, the framing, the TLS server, the session limits and rate limit,
the ticket checks, the ledger (receipts byte for byte, retries, every error, `AUTO_END`, queue
limits, damaged files, failed writes), and complete request flows (check-in, sync, retry, query,
check-out) inside TLS. [CODE-DOCUMENTATION.md](../../CODE-DOCUMENTATION.md#17-host-tests) lists
what each test file checks.

They need Python 3.9 or newer, a C++ compiler, the ArduinoJson library (found in the Arduino
sketchbook, or set `ARDUINOJSON_SRC` to its `src` folder) and the mbedTLS 2.28 sources, the
version of the board package, but no board:

```sh
# once: download and unpack https://github.com/Mbed-TLS/mbedtls/archive/refs/tags/v2.28.7.tar.gz
export MBEDTLS_SRC=<folder>/mbedtls-2.28.7
python terminal/firmware/booking_terminal/tests/run_host_tests.py
```

The compiler is taken from `CXX` (and `CC` for mbedTLS, derived from `CXX` if not set). Without
an installed compiler, `pip install ziglang` and `CXX="python -m ziglang c++"` work too. The tests
build with `-Wall -Wextra -Werror` and end with `<n> checks, 0 failures`.

The vector file still describes BLE v1 as well (protocol section 17). Its handshake and encrypted
frames are not used for v4; the `PROOF` signatures of the tests are made over the `BLEBK4` string
with the TEST-ONLY device key of the vector file.

### Provisioning check (on the terminal)

Runs the USB commands on the real terminal, including the curve check of mbedTLS with the invalid
public keys of the vector file. It needs `pip install pyserial cryptography`. It **erases the
terminal** and provisions it with the TEST-ONLY scenario of the vector file (terminal 7,
resource 3, backend key `tk-test`, label `Box 01`), so never run it on a terminal that guards
anything:

```sh
python terminal/firmware/booking_terminal/tests/provision_check.py <PORT>                  # setup mode
python terminal/firmware/booking_terminal/tests/provision_check.py <PORT> --after-restart  # after a power cycle: state kept?
python terminal/firmware/booking_terminal/tests/provision_check.py <PORT> --normal-mode    # jumper removed
```

Without a jumper wire, the development build with `SETUP_MODE_DEV` always starts in setup mode
(add `-DSETUP_MODE_DEV` to `compiler.cpp.extra_flags`). It does not check the setup input itself.
Flash the normal build again afterwards: with this build anyone with a USB cable can reprovision
or erase the terminal. `SETUP_MODE_DEV` must not be set in any other build.

### Access check (on the terminal)

Runs check-ins at the box without the app. The development build with `CHECKIN_FIXTURE_DEV` adds
the USB commands `testCheckIn` (a CHECK_IN with the TEST-ONLY device key of the vector file;
fields `bid`, `bend`, `op`, `jti`, and optional `nbf` and `exp` for the ticket window), `testState`, `testSync` (the next `SYNC_RESULT`) and `testErase` (deletes all records). The script
checks the receipts and their signatures, the repeated `op`, the rejections, the automatic `AUTO_END` of an overdue loan (door open and closed) and the
latch, and asks you to open and close the door. It needs a provisioned terminal with a `TRUSTED`
clock and **deletes all records**. Power the servo from the 5 V adapter (K1/K3), the Nano from the
laptop USB, K4 jumpered to a GND pin of the Nano, the box's USB-C cable unplugged:

```sh
arduino-cli compile --fqbn arduino:esp32:nano_nora --build-path build/terminal-dev \
  --build-property "compiler.cpp.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1 -DCHECKIN_FIXTURE_DEV" \
  --build-property "compiler.c.extra_flags=-DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1" \
  terminal/firmware/booking_terminal
arduino-cli upload -p <PORT> --fqbn arduino:esp32:nano_nora --input-dir build/terminal-dev terminal/firmware/booking_terminal
python terminal/firmware/booking_terminal/tests/access_check.py <PORT> --terminal-key <publicKey>
```

`<publicKey>` is the key that `keygen` printed during provisioning; the backend stores it as
`public_key` of the terminal. The web admin shows only its fingerprint.

Flash the normal build again afterwards. `CHECKIN_FIXTURE_DEV` must not be set in any other build:
anyone with a USB cable could open the box with it.

### With the app

The radio path (PSM, L2CAP channel, TLS, `HELLO`) needs a phone that opens L2CAP channels.
Windows cannot, so the `bleak`-based reference tool in `tools/ble-ref` has not been ported to v4
(protocol section 17). Test with the mobile app.

## Check with a BLE scanner

Use a standard BLE scanner app on a phone, e.g. nRF Connect:

1. Flash the firmware, provision the terminal and check the startup log above.
2. Scan and find the device with its label, e.g. `Box 01`. Because of the low TX power, hold the
   phone close to the terminal (about 1 m). The RSSI shown by the scanner should drop clearly
   with distance.
3. Compare its raw advertising data and Scan Response with the table in
   [Advertising content](#advertising-content).
4. Check that the advertised service is `fd698d10-c5c7-429b-9fb3-18a41dd73998`.
5. Connect: the log shows `Phone connected` and the device disappears from other scanners.
6. The Booking Service has one characteristic, `3f596a06-9996-4c2c-86a0-2ab2dcf73531`; reading it
   gives `80 00` (PSM `0x0080`).
7. Disconnect: the terminal ends the connection after 10 s without an L2CAP channel; the log
   shows `Phone disconnected` and the device is visible again.

## Open points

- **Blocking write:** NimBLE-Arduino 2.6.0 waits without a time limit for new credits when the
  phone has used up its credits, and a disconnect does not end that wait. If a phone disconnects
  at exactly that moment, the terminal hangs until it is reset. The terminal sends little (about
  1 KB for the TLS handshake, under 1 KB per answer), so a phone rarely runs out of credits.
- **BLE stack or TX power failure:** if the BLE stack cannot start or the TX power cannot be set,
  the terminal needs a reset; it does not retry by itself.
- **Setup pin:** D4 is not used by the box wiring in
  `docs/verification/terminal-hardware-prototype.md`; the wiring table does not list the jumper yet.
- **Link diagnostics** are on by default (`kLinkDiagnostics`); switch them off once the link is
  considered stable.
- **No flash or NVS encryption** in the prototype (protocol section 10.8, D-S14).
