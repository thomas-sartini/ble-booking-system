# ble-ref – BLE Access Protocol reference tool

Python 3 reference implementation of version 1 of the BLE Access Protocol, together with the shared test vectors in [`tools/ble-ref/ble-test-vectors.json`](ble-test-vectors.json).

> **Version 1 only.** The terminal and the apps use [protocol version 4](../../docs/specs/ble/protocol.md) (TLS over L2CAP). The tool has not been ported: its BLE commands do not work with the current terminal. The keys, tickets, updates and receipts of the vector file are still used by the tests of the backend, the apps and the terminal.

> **TEST-ONLY.** Every key, nonce and ID built into this tool or written to the vector file is public. Never provision these keys on a terminal that guards anything, and never configure them in a deployed backend. Never pass a production key to `mint-ticket` or `mint-update`.

## Contents

| Path | Purpose |
|:--|:--|
| `bleref/encoding.py` | strict b64u, `dkid`, UUID/int checks, signing-string values |
| `bleref/crypto.py` | P-256 keys and point validation, raw `r‖s` ECDSA, ECDH, HKDF, AES-128-GCM channel with counters |
| `bleref/protocol.py` | `HS`/`PROOF`/`RCPT` strings, JWS ticket and update, receipts |
| `bleref/framing.py` | chunking and reassembly |
| `bleref/terminal.py` | terminal state machine, ticket checks, op log, loans, `AUTO_END`, clock, rate limit |
| `bleref/app.py` | app side: handshake and terminal verification, SYNC, CHECK_IN, CHECK_OUT, QUERY |
| `bleref/memlink.py` | in-memory link app ↔ terminal (with framing) for the simulation |
| `bleref/discovery.py` | terminal selection: candidates by RSSI, keep the first verified `HELLO_ACK` |
| `bleref/ble_client.py` | bleak transport (central), service-UUID scan |
| `bleref/fake_terminal.py` | bless transport (peripheral), experimental |
| `bleref/testkeys.py` | the fixed TEST-ONLY keys and scenario values |
| `bleref/vectors.py`, `generate_vectors.py` | build and write the vector file |
| `tests/` | pytest suite |

## Setup

```sh
cd tools/ble-ref
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt               # cryptography, bleak, pytest
.venv/bin/pip install -r requirements-peripheral.txt    # optional, only for fake-terminal (bless)
```

Python 3.10 or newer. `cryptography` ≥ 44 is needed for RFC 6979 signatures in the generator.
On macOS the terminal app running the tool needs Bluetooth permission (System Settings → Privacy & Security → Bluetooth).

## Tests and vectors

```sh
.venv/bin/python -m pytest                     # all tests
.venv/bin/python generate_vectors.py           # rewrite tools/ble-ref/ble-test-vectors.json
.venv/bin/python generate_vectors.py --check   # fail if the file is out of date
```

The tests check that:

- the vector file equals the generator output (the file is reproducible: fixed keys, fixed nonces, RFC 6979 signatures);
- every positive vector verifies, and HKDF and AES-GCM outputs match byte for byte (HKDF is cross-checked with a second, stdlib-only implementation);
- every entry in `negative` is rejected (or gives the listed terminal error code);
- an in-memory simulation (app side + terminal side, real framing and encryption) completes check-in → check-out → acknowledgement, in encrypted and stage 1 plaintext mode, and **reproduces the `frames` section byte for byte** when run with the test keys and nonces;
- retry of a known `op` (v0.4): lost `RESULT` then retry with the same `op` and an expired or a new ticket, lost check-out `RESULT`, `DOOR_OPEN` then retry (also with `AUTO_END`), `OP_CONFLICT` (other `bid`, device or `act`), the ticket signature and terminal are still checked, the `PROOF` must come from the saved device key;
- clock (v0.4): a TRUSTED clock only moves forward, an UNTRUSTED one is set to the update's `iat`;
- error paths: lost `RESULT` + `QUERY`, `STORAGE_ERROR` + `NOT_FOUND`, ticket reuse, copied ticket with another device, check-out by another device, `RESOURCE_IN_USE`, `ALREADY_STARTED`, `DOOR_OPEN` and retry, overdue loan with `AUTO_END`, untrusted clock, `CHALLENGE_EXPIRED`, fake terminal, tampered frame, `UNSUPPORTED_VERSION`, `OP_CONFLICT`, rate limit, `STORAGE_FULL`;
- the CLI mint commands produce JWS the reference verifier accepts.

## Commands

Run as `.venv/bin/python -m bleref <command>`. Keys are given as `test:<name>` (built-in TEST-ONLY key: `backend`, `terminal`, `device`, `other_device`, `other_terminal`, …) or as a path to a PKCS#8 PEM file.

| Command | Purpose |
|:--|:--|
| `keys` | print public keys and `dkid` of the built-in test keys |
| `mint-ticket --bid --rid --tid [--dpk] [--iat] [--bend] [--jti] [--key] [--kid] [--json]` | create a ticket; default key `test:backend`, kid `tk-test`, `dpk` = `test:device`, `iat` = now |
| `mint-update --tid [--ack] [--iat] [--key] [--kid] [--json]` | create a terminal update |
| `checkin --tid --rid --terminal-key --ticket [--op] [--update] [--device-key]` | check in at a real terminal over BLE |
| `checkout --tid --rid --terminal-key --bid [--op] [--update] [--device-key]` | check out at a real terminal |
| `query --tid --rid --terminal-key --op --bid --act` | ask for the saved receipt of an operation |
| `fake-terminal [--tid] [--rid] [--identity-key] [--backend-key] [--name]` | act as a terminal (experimental, see below) |
| `attack <replay\|reuse-ticket\|wrong-device\|wrong-terminal\|clock-rollback\|tamper>` | **structure only**; prints "not implemented" and exits 2. Logic follows in T-116. |

Common BLE options: `--scan-timeout` (default 10 s), `--update <jws or @file>` (sent in `SYNC`), `--no-sync`, `--plaintext` (only for `BLE_PLAINTEXT_DEV` firmware), `--chunk-size`, `-v` (print decrypted messages). `--ticket` also accepts `@file`.

Exit codes: `0` success (prints the verified receipt as JSON), `2` the terminal answered `ERROR` (prints `code` and `final`), `3` no verified terminal found, verification failure or lost connection (if the connection was lost after `PROOF`, the result is unknown: run `query` with the same `op`).

### Finding the terminal

Discovery follows [advertising and discovery](../../docs/specs/ble/advertising-and-discovery.md). Terminals advertise only the BLE Booking Service UUID `fd698d10-c5c7-429b-9fb3-18a41dd73998` (plus an optional neutral display name); the advertisement contains no terminal ID. The client therefore:

1. scans for `--scan-timeout` seconds, filtered by the service UUID (and checks the UUID again in code);
2. sorts the candidates by RSSI, strongest first (a hint, not a distance);
3. connects to each in turn and sends `HELLO`; it keeps the first candidate whose `HELLO_ACK` reports the expected `--tid`/`--rid` **and** carries a valid signature by `--terminal-key`;
4. disconnects from every other candidate right after `HELLO_ACK` (it has received nothing but `HELLO`) and tries the next one. A plain `ERROR` from an unverified device also moves on.

`--tid` and `--rid` are the expected terminal, checked in the signed `HELLO_ACK`; they are not scan filters. The displayed name is never used for a decision. An error **after** the terminal was verified is final for this run and is never retried on another candidate.

Example against a terminal provisioned with the test backend key:

```sh
TICKET=$(.venv/bin/python -m bleref mint-ticket --bid 1234 --rid 3 --tid 7)
UPDATE=$(.venv/bin/python -m bleref mint-update --tid 7)
.venv/bin/python -m bleref checkin --tid 7 --rid 3 --terminal-key <terminal publicKey from keygen> \
    --ticket "$TICKET" --update "$UPDATE" -v
.venv/bin/python -m bleref checkout --tid 7 --rid 3 --terminal-key <…> --bid 1234
```

The terminal must have been provisioned with `backendKeys: [{"kid":"tk-test","publicKey":<keys.backend.public_b64u>}]` (see `keys`).

### fake-terminal on macOS

Feasible with [`bless`](https://github.com/kevincar/bless) (CoreBluetooth `CBPeripheralManager`), but **experimental and not yet tested against a real phone**. It advertises the service UUID with a neutral Local Name (`--name`, default `Lending Station`, plain ASCII ≤ 20 characters, never the terminal ID). macOS limits:

- A peripheral cannot disconnect a central. When the contract says "disconnect", the fake terminal drops the session and ignores further writes; the app must disconnect itself.
- CoreBluetooth reports subscriptions, not connections, and advertising is not stopped while a central is connected (the v0.4 contract says it should be).
- The negotiated notification size is not exposed through `bless`; chunks use `--chunk-size` (default 20 = MTU 23 − 3, always safe, slower).
- The 5 s / 15 s / 60 s connection timeouts of the terminal are not enforced (only the 10 s challenge timeout).
- State is in memory only; restart = factory reset.

It is good enough to develop the app's handshake, framing and message flow; final acceptance must be done against the real terminal (S4).

## Vector file: how each team uses it

The file is JSON; all sections refer to the same scenario (`tid 7`, `rid 3`, `bid 1234`, test keys). Byte values on the wire are b64u, internal byte values are lowercase hex. String fields named `hs`, `string`, `plaintext`, `hello`, `hello_ack` hold the **exact** UTF-8 bytes that were signed or encrypted.

| Section | Content |
|:--|:--|
| `keys` | private scalar (hex), PKCS#8 PEM and public key (b64u + hex) for backend (`kid tk-test`), terminal, device (with `dkid`), app ephemeral, terminal ephemeral |
| `ticket` | header, claims, JWS, `now` at which it is valid, `time_checks` for the ±30 s boundaries |
| `handshake` | `HELLO`, `HELLO_ACK`, both nonces, `hs`, its signature, `th` (hex + b64u), `Z`, `kA2T`, `kT2A` |
| `frames` | one complete encrypted check-in session: 3 messages per direction with counter, nonce, plaintext, `ciphertext‖tag` |
| `proof` | challenge, `PROOF` string, signature; variants for CHECK_OUT and QUERY |
| `receipt` | receipt JSON, `RCPT` string; a high-S variant that must be accepted; CHECK_OUT and AUTO_END variants |
| `update` | header, claims, JWS |
| `framing` | (informative, extra) the `HELLO` message chunked at 20 and 244 bytes |
| `negative` | list of `{id, kind, description, <inputs>, expect}`; see below |

**Rules.** HKDF and AES-GCM outputs MUST match byte for byte. ECDSA signatures in the file are deterministic only for reproducibility: **verify** them, never compare signature bytes (your own implementation will produce different, equally valid signatures). A good self-test is to sign the same string yourself and check that the reference verifies it.

**`negative[].kind` → what to do:**

| kind | Input | Expected |
|:--|:--|:--|
| `public_key` | `public_b64u` | your point validation rejects it |
| `b64u` | `input` | your strict decoder rejects it (includes a non-canonical string) |
| `ticket` | `jws` (evaluate at `now` if present, else `ticket.now`, terminal `tid 7`/`rid 3`, trusted clock) | your ticket verification returns the `expect` code |
| `update` | `jws` | ignored: no change to `ack`, clock or last `iat` |
| `frame` | `key_hex`, `expected_counter`, `data_hex` | AES-GCM decryption fails |
| `receipt` | `receipt` | signature/format check fails (verify with `keys.terminal`) |
| `handshake` | `hs`, `sig` | signature check with `keys.terminal` fails → app disconnects |
| `proof` | `proof_string`, `sig` | signature check with `keys.device` fails (`PROOF_INVALID`) |
| `framing` | `chunks_hex` | the reassembler drops the connection |

**Backend (Java, Nimbus + java.security).** Load `keys.backend.private_pkcs8_pem` in a test profile only. Tests: your JWS for `ticket.claims` verifies with the reference public key (and `ticket.jws` verifies with yours); `exp` formula; `receipt.*` verifies with `keys.terminal` (convert raw `r‖s` to DER for `Signature.verify`); the high-S variant is accepted; `negative` kinds `receipt`, `public_key`, `b64u` are rejected; `dkid` of `keys.device` equals `keys.device.dkid`.

**App (Kotlin / Swift).** Keystore/Secure Enclave keys cannot be imported, so tests use software keys from `keys.*` (`KeyFactory` + PKCS#8 on Android, `P256.Signing.PrivateKey(rawRepresentation:)` from `private_scalar_hex` on iOS). Tests: `hs` signature verifies; `Z`/`kA2T`/`kT2A` from the two ephemeral keys and `hs`; encrypt `frames.app_to_terminal` plaintexts and compare, decrypt `frames.terminal_to_app`; build `proof.string` from its parts; verify `receipt`; reject `negative` kinds `handshake`, `frame`, `receipt`, `framing`, `b64u`, `public_key`. Note: CryptoKit `ECDSASignature(rawRepresentation:)` already uses raw `r‖s`; Android returns DER and must convert.

**Terminal (C++ / mbedTLS).** Embed values in a unit test build (e.g. generate a header from the JSON). Tests: `mbedtls_ecp_check_pubkey` accepts `keys.*` and rejects `negative` `public_key`; `ticket.jws` verifies with `keys.backend` and all `negative` `ticket` cases return the `expect` code in the order of the reference checks; derive `Z`/keys with `mbedtls_ecdh` + `mbedtls_hkdf`; encrypt/decrypt `frames` with `mbedtls_gcm`; sign `hs` with your key and let the reference verify, verify `proof.sig_b64u` with `keys.device`; `negative` `frame`, `framing`, `update`.

All teams: `python generate_vectors.py --check` must pass in CI if the vector file is touched; change the contract first, then the generator, then regenerate.

## Contract version

The tool implements contract **v0.4**. The questions found while building it (idempotent retry of a known `op`, clock never moved back by an update, `RATE_LIMITED` timing, `PROOF` with another `op`, exact JWS header members, framing errors, canonical b64u, the example provisioning date) were resolved in contract v0.4. When the contract changes again: contract first, then `bleref`, then `generate_vectors.py`.
