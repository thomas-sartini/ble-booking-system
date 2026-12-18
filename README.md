# BLE Booking System

`ble-booking-system` is a project for the IIP module at Lucerne University of Applied Sciences and Arts (HSLU). It aims to design and prototype a secure system for reserving and using shared resources. Users identify themselves at a terminal via Bluetooth Low Energy (BLE), connecting a reservation to the actual check-in and check-out of a room, device, or other resource.

The project brings together user management, booking, access control, usage tracking, and billing. Its scope and expected outcomes are recorded in the [project documents](docs/README.md#project); the academic report is written in Markdown and built as [one PDF](docs/README.md).

The original [project assignment](docs/project/assignment.pdf) is summarized in [docs/project/assignment.md](docs/project/assignment.md). This project's implementation focuses on BLE.

## Project status

The prototype is implemented: backend, web app, Android and iOS apps and the door terminal. Booking, check-in, check-out, automatic end of an overdue loan and billing were tested end to end on real devices, see [end-to-end tests](docs/architecture/end-to-end-tests.md). The state of each expected result is in [expected results](docs/project/expected-results.md).

## System overview

The prototype covers:

- Invitation-based accounts, authentication and the roles Student, Staff and Admin.
- Resource availability, reservations, walk-ins and booking management.
- BLE identification at an offline door terminal, with check-in and check-out.
- Usage-based cost calculation, PDF invoices with a Swiss QR bill and payment status.
- Email notifications and an audit trail for relevant events.

The components and how they work together are described in the [architecture overview](docs/architecture/overview.md), the requirements in the [requirements register](docs/project/requirements.md).

## Repository layout

| Path | Purpose |
|:--|:--|
| [`backend/`](backend/README.md) | Spring Boot REST API with PostgreSQL |
| [`web/`](web/README.md) | React web app for booking and administration |
| [`mobile/`](mobile/README.md) | Kotlin Multiplatform core, Android and iOS apps |
| [`terminal/`](terminal/README.md) | Firmware of the door terminal |
| [`database/`](database/README.md) | Local database setup |
| [`tools/`](tools/ble-ref/README.md) | BLE reference tool and shared test vectors |
| [`docs/`](docs/README.md) | Architecture, specifications, hardware, project documents and report |

To run the complete system on a development computer, follow the [local setup](docs/local-setup.md). Each component folder has its own instructions.

## Docker Setup

The project uses Docker Compose for local development. The setup includes PostgreSQL, Mailpit (a local mail catcher) and the Spring Boot backend; the web app is optional (`--profile web`). The hosted prototype is described in [deployment](docs/architecture/deployment.md).

### Prerequisites

- Docker and Docker Compose installed
- `.env` file in the project root (copy from `.env.example` and adjust values)

### Running with Docker Compose

**Start all services (database + backend):**
```bash
docker compose up --build
```

**Start only the database and Mailpit (for local backend development):**
```bash
docker compose up -d postgres mailpit
```

**Stop all services:**
```bash
docker compose down
```

### Backend Docker Image

The backend uses a multi-stage Dockerfile:
- **Build stage:** Uses `eclipse-temurin:25-jdk-alpine` with Maven wrapper to build the application
- **Runtime stage:** Uses `eclipse-temurin:25-jre-alpine` with a non-root user for security
- **JVM options:** Configured with `-XX:MaxRAMPercentage=75.0` for container environments

### Environment Variables

The backend container requires these environment variables (defined in `.env`):

| Variable | Description | Example |
|:--|:--|:--|
| `DB_HOST` | PostgreSQL host | `postgres` (in Docker), `localhost` (local) |
| `DB_PORT` | PostgreSQL port | `5432` (in Docker), `5433` (local) |
| `POSTGRES_DB` | Database name | `ble_booking_db` |
| `POSTGRES_USER` | Database user | `postgres` |
| `POSTGRES_PASSWORD` | Database password | (set securely) |
| `JWT_SECRET` | JWT signing key (min 32 chars) | (generate randomly) |
| `APP_CORS_ALLOWED_ORIGINS` | CORS allowed origins | `http://localhost:5173` |
| `SPRING_PROFILES_ACTIVE` | Spring profile | `dev` |
| `DEV_USER_PASSWORD` | Dev user password (dev profile only) | (set securely) |
| `PORT` | Application port (optional) | `8080` (default) |

### Health Check

The backend exposes a health endpoint at `/actuator/health` (no authentication required):
```bash
curl http://localhost:8080/actuator/health
```

Expected response:
```json
{"status":"UP"}
```

## Planning and work tracking

Requirements and expected results are maintained in `docs/project/`. Epics are described in the [product backlog](docs/project/product-backlog.md), which also indexes user stories. Detailed user stories, tasks, and spikes are managed as GitHub Issues; tasks and spikes are not duplicated in Markdown.

## Build the report

The report uses Pandoc and XeLaTeX to produce a single PDF. Follow the [report setup guide](docs/README.md) for prerequisites and document structure. From the repository root:

```sh
sh docs/report/build.sh
```

On Windows PowerShell:

```powershell
.\docs\report\build.ps1
```

The generated PDF is written to `docs/report/output/`. The report structure follows the supplied HSLU WIPRO/BAA report guide, valid from autumn semester 2025.
