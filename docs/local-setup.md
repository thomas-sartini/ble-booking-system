# Local Setup

This guide starts the complete system on a development computer: database, backend, web app, mobile app and door terminal. At the end, a short smoke test checks that all components work together. The hosted environment is described in [deployment](architecture/deployment.md).

## Prerequisites

| Component | Needs |
|---|---|
| All | Git, Docker with Docker Compose |
| Backend | Java 25 (only to run it outside Docker; the Maven wrapper `mvnw` is included) |
| Web app | Node.js (current LTS or newer; the Docker build uses Node 26) and npm |
| Mobile app | Android Studio with an Android phone (BLE does not work in the emulator); for iOS a Mac with Xcode |
| Terminal | Arduino Nano ESP32 with the box hardware, `arduino-cli` or Arduino IDE, USB cable |

## 1. Configuration

```sh
git clone https://github.com/thomas-sartini/ble-booking-system.git
cd ble-booking-system
cp .env.example .env
```

Set at least these values in `.env`; the file is not committed:

| Variable | Value |
|---|---|
| `POSTGRES_PASSWORD` | Any password for the local database |
| `JWT_SECRET` | Random value with at least 32 characters, e.g. `openssl rand -base64 48` |
| `DEV_USER_PASSWORD` | Password of the demo users (see step 2) |
| `BLE_TICKET_PRIVATE_KEY`, `BLE_TICKET_KID` | Only needed with a real terminal: a fixed ticket key, created as described in `.env.example`. Without it the backend creates a new key at every start, and a provisioned terminal no longer accepts the tickets. |

All other values in `.env.example` already fit the local setup. The complete list of variables is in [deployment](architecture/deployment.md#configuration).

## 2. Database, email and backend

```sh
docker compose up --build
```

This starts PostgreSQL (port 5433), Mailpit and the backend (port 8080). The backend runs with the `dev` profile, which creates three demo users and demo resources at the first start:

| User | Role | Password |
|---|---|---|
| `dev@example.com` | Admin | `DEV_USER_PASSWORD` |
| `student@example.com` | Student | `DEV_USER_PASSWORD` |
| `staff@example.com` | Staff | `DEV_USER_PASSWORD` |

Check that the backend is running:

```sh
curl http://localhost:8080/actuator/health
# {"status":"UP"}
```

All emails (invitations, booking confirmations, invoices) arrive in Mailpit at <http://localhost:8025>.

**Backend from the IDE instead of Docker:** start only the database and Mailpit with `docker compose up -d postgres mailpit`, then run the backend with `cd backend && ./mvnw spring-boot:run` and the variables from `.env` (`DB_HOST=localhost`, `DB_PORT=5433`, `SPRING_PROFILES_ACTIVE=dev`).

## 3. Web app

```sh
cd web
cp .env.example .env.local
npm install
npm run dev
```

The web app runs at <http://localhost:5173> and uses the backend at `http://localhost:8080`. Log in with one of the demo users. With `VITE_USE_MOCKS=true` in `.env.local`, the web app runs without a backend against built-in mock data.

## 4. Mobile app

The app communicates with the backend over HTTPS. By default it uses the hosted backend (`ApiConfig.BASE_URL` in [`sharedLogic`](../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/communication/networking/ApiConfig.kt)). To use the local backend, set this address to an HTTPS URL of the local backend, for example through a tunnel; Android does not allow unencrypted HTTP.

- **Android:** open `mobile/` in Android Studio and run `androidApp` on a phone with Bluetooth, or build it with `./gradlew :androidApp:assembleDebug`. Allow the Bluetooth permissions at the first start.
- **iOS:** open `mobile/iosApp` in Xcode and run it on an iPhone.

After the login, the app registers the phone's device key with the backend automatically.

## 5. Terminal

The full instructions are in the [firmware README](../terminal/firmware/booking_terminal/README.md). In short:

1. Install the board package `arduino:esp32` and the libraries NimBLE-Arduino, ArduinoJson and RTClib, then build and flash the sketch `terminal/firmware/booking_terminal`.
2. Connect D4 to GND with the setup jumper and restart. In the serial monitor (115200 baud), send `{"cmd":"keygen"}`.
3. In the web app (Admin → Terminals), register the terminal for a resource with the returned public key and copy the provisioning bundle.
4. Send `{"cmd":"provision","bundle":{…},"label":"Box 01"}`, remove the jumper and restart. The terminal now advertises and waits for phones.

The backend that issues the tickets must use the same ticket key as during provisioning (step 1, `BLE_TICKET_PRIVATE_KEY`).

**Without hardware:** the terminal's logic can be tested on the computer with `python terminal/firmware/booking_terminal/tests/run_host_tests.py` (see the firmware README for the required mbedTLS sources).

## 6. Smoke test

These steps check that all components work together:

| Step | Expected result |
|---|---|
| 1. `curl http://localhost:8080/actuator/health` | `{"status":"UP"}` |
| 2. Log in to the web app as `student@example.com` and book the resource with the terminal for a slot starting within the next 10 minutes | The booking appears under *My bookings*; a confirmation email appears in Mailpit |
| 3. Log in to the app with the same user, open the booking and start the check-in at the terminal | The app finds the terminal, the latch opens, the booking shows *checked in* in the web app |
| 4. Close the door and check out in the app | The latch locks, the booking is *completed* |
| 5. Open *Invoices* in the web app | An invoice for the booking exists, with PDF and QR bill; the invoice email is in Mailpit |
| 6. Log in as `dev@example.com` and open Admin → Audit log | Check-in, check-out and invoice are recorded |

Without terminal hardware, steps 1, 2 and 6 can still be checked; the web app's [end-to-end tests](architecture/end-to-end-tests.md#web-booking-flows) (`cd web && npm run e2e`) run the booking flows automatically against the local backend.

## Tests

| Component | Command |
|---|---|
| Backend (needs Docker for Testcontainers) | `cd backend && ./mvnw verify` |
| Web app | `cd web && npm run lint && npm test` |
| Mobile app | `cd mobile && ./gradlew :sharedLogic:allTests :androidApp:testDebugUnitTest` |
| Terminal | `python terminal/firmware/booking_terminal/tests/run_host_tests.py` |
