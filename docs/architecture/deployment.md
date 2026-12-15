# Deployment Architecture

The system runs in two environments with the same container images: locally with Docker Compose for development, and on the hosting platform Railway for the hosted prototype. The door terminal is not deployed over the network; it is set up once over USB.

## Overview

```mermaid
flowchart LR
    subgraph railway["Railway (region Europe West)"]
        web["Web<br/>nginx + static React build"]
        backend["Backend<br/>Spring Boot"]
        db[("PostgreSQL")]
    end
    browser["Browser"] -->|HTTPS| web
    browser -->|"HTTPS, REST"| backend
    phone["Mobile app"] -->|"HTTPS, REST"| backend
    backend --> db
    backend -->|"HTTPS API"| brevo["Brevo<br/>email"]
    phone <-->|"BLE, TLS"| terminal["Door terminal<br/>(no network)"]
```

The web container only delivers static files; the browser calls the backend directly. The backend is the only component with access to the database.

## Containers

| Service | Image | Notes |
|---|---|---|
| Backend | Multi-stage build: Maven build on a JDK image, runs on a Java 25 JRE image as a non-root user | Port 8080, health check `/actuator/health`. Flyway migrates the database at startup. |
| Web | Multi-stage build: `npm run build` on Node, served by nginx | The backend URL is set at build time (`VITE_API_URL`). The build fails if the development mock worker is included. nginx serves `index.html` for all app routes and adds security headers. Health check `/healthz`. |
| Database | PostgreSQL 18 | Persistent volume. Locally on port 5433. |
| Mailpit (local only) | Mail catcher | All local emails can be read at `http://localhost:8025`. |

## Local environment (Docker Compose)

`docker compose up` starts the database, Mailpit and the backend; the web container is optional (`--profile web`), because during development the web app usually runs with the Vite development server. All settings come from a `.env` file in the repository root; [`.env.example`](../../.env.example) lists the variables. The local backend runs with the `dev` profile, which creates demo users and resources and a test terminal. Step-by-step instructions are in [local setup](../local-setup.md).

## Hosted environment (Railway)

| Aspect | Setting |
|---|---|
| Services | Backend, web and a managed PostgreSQL in one Railway project |
| Source | GitHub repository, branch `main`; each service builds only from its own folder (`/backend`, `/web`) and only redeploys when files in it change |
| Deployment trigger | Every merge to `main`, after the GitHub checks (tests, lint, build) have passed |
| Domains | `ble-booking-web.up.railway.app` (web), `ble-booking-backend.up.railway.app` (backend), HTTPS terminated by Railway |
| Database access | Only from the backend over Railway's private network; no public database port |
| Email | Brevo HTTP API, because Railway blocks outgoing SMTP on the plan used |
| Instances | One instance per service; restart on failure |

The hosted prototype also runs with the `dev` profile so that demo users exist for the presentation. A production setup would use a separate profile without demo data.

## Configuration

All configuration is passed as environment variables; secrets exist only in `.env` (local, not committed) or as Railway variables.

| Group | Variables | Purpose |
|---|---|---|
| Database | `DB_HOST`, `DB_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | Connection |
| Security | `JWT_SECRET` (≥ 32 bytes), `APP_CORS_ALLOWED_ORIGINS` | Access tokens, allowed web origin |
| BLE tickets | `BLE_TICKET_PRIVATE_KEY`, `BLE_TICKET_KID`, optionally `BLE_TICKET_NEXT_*` | Ticket signing key and key rotation |
| Email | `APP_MAIL_ENABLED`, `APP_MAIL_PROVIDER` (`smtp` or `brevo`), `APP_MAIL_FROM`, `BREVO_API_KEY` or `SPRING_MAIL_*` | Email delivery |
| Links and invoices | `APP_WEB_BASE_URL`, `APP_INVOICE_CREDITOR_*` | Links in emails, creditor address on invoices |
| Development | `SPRING_PROFILES_ACTIVE`, `DEV_USER_PASSWORD`, `APP_BLE_SEED_TEST_TERMINAL` | Demo data; the test terminal is only seeded locally and never on Railway |
| Web (build time) | `VITE_API_URL` | Backend URL compiled into the web app |

## Terminal provisioning

The terminal has no network connection, so it is set up by an admin with physical access:

1. Flash the firmware and start the terminal in setup mode (setup jumper), connected over USB.
2. The terminal generates its identity key and prints the public key.
3. In the web app (Admin → Terminals), the admin registers the terminal for a resource with this public key. The backend returns a **provisioning bundle**: terminal ID, resource ID, the backend's public ticket key(s) and the current time.
4. The admin sends the bundle to the terminal over USB. The terminal stores it, creates its TLS certificate, and is ready after a restart.

From then on, the terminal only communicates with phones over BLE. To take a terminal out of service, the admin sets it to `INACTIVE` (maintenance: no new tickets) or `REMOVED` (lost or compromised: receipts are rejected). Details: [terminal firmware](terminal.md) and [BLE security](../specs/ble/security.md).

## Mobile app

The mobile app is not part of the hosted deployment. For the prototype it is built and installed from the development tools; the backend URL is part of the app configuration. See [mobile architecture](mobile.md).

Related: [Overview](overview.md) · [Security](security.md) · [Local setup](../local-setup.md)
