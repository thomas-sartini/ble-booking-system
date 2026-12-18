# Documentation

This folder holds the documentation of the BLE Booking System, developed as the IIP1 project at the Lucerne University of Applied Sciences and Arts (HSLU). It has two parts:

- **The project report**: the academic report submitted for the IIP1 module at HSLU. It is one PDF of about 25 pages that presents the project as a whole: problem and vision, state of research, concepts, methods, implementation, validation and outlook. Its structure follows the HSLU report guide. It is written in Markdown in [`report/`](report/) and built with Pandoc.
- **Technical documentation**: separate Markdown files with the details: architecture, specifications, hardware and project records. The report gives the overview and links to these files for the details.

## Structure

```text
docs/
├── README.md                  # this file
├── local-setup.md             # run the complete system locally
├── report/                    # project report (PDF)
├── project/                   # assignment, requirements, use cases, backlog
├── architecture/              # how the system is built
├── hardware/                  # door terminal prototype
└── specs/                     # interface and protocol specifications
    ├── api/
    └── ble/
```

## Contents

### Getting started

| Document | Content |
|---|---|
| [local-setup.md](local-setup.md) | Run the complete system locally: prerequisites, environment variables, database, backend, web, mobile and terminal. |

### Project

| Document | Content |
|---|---|
| [project/assignment.md](project/assignment.md) | Summary of the original project assignment. |
| [project/requirements.md](project/requirements.md) | Functional and non-functional requirements. |
| [project/expected-results.md](project/expected-results.md) | Expected results and how each one is verified. |
| [project/use-cases.md](project/use-cases.md) | Use cases for students, staff and admins. |
| [project/product-backlog.md](project/product-backlog.md) | Backlog structure: epics, user stories, enablers, tasks and spikes. |

### Architecture

| Document | Content |
|---|---|
| [architecture/overview.md](architecture/overview.md) | Components, how they communicate and the main technology choices. |
| [architecture/backend.md](architecture/backend.md) | Backend modules, layers, authentication and error handling. |
| [architecture/web.md](architecture/web.md) | Web application structure, navigation and screens. |
| [architecture/mobile.md](architecture/mobile.md) | Shared mobile core, Android and iOS apps, BLE and secure storage. |
| [architecture/terminal.md](architecture/terminal.md) | Door terminal firmware modules, local storage and recovery. |
| [architecture/data-model.md](architecture/data-model.md) | Entities, relationships, constraints and migrations. |
| [architecture/security.md](architecture/security.md) | Security concept: threats, authentication, roles, keys and audit log. |
| [architecture/deployment.md](architecture/deployment.md) | Containers, configuration, environments and terminal provisioning. |
| [architecture/end-to-end-tests.md](architecture/end-to-end-tests.md) | End-to-end tests: the test runs on real devices and the automated web tests. |

### Hardware

| Document | Content |
|---|---|
| [hardware/selection.md](hardware/selection.md) | Requirements, compared boards and the chosen setup. |
| [hardware/firmware-stack.md](hardware/firmware-stack.md) | Compared firmware stacks, decision and toolchain. |
| [hardware/assembly.md](hardware/assembly.md) | Enclosure, latch, power, wiring and cutting list. |
| [hardware/purchases.md](hardware/purchases.md) | Ordered parts, prices and budget. |
| [hardware/bring-up-tests.md](hardware/bring-up-tests.md) | Hardware tests of the assembled prototype. |

### Specifications

| Document | Content |
|---|---|
| [specs/api/rest-api.md](specs/api/rest-api.md) | REST endpoints, formats, permissions and error contract. |
| [specs/api/billing.md](specs/api/billing.md) | Pricing, invoices, payment status and Swiss QR bill. |
| [specs/ble/protocol.md](specs/ble/protocol.md) | BLE service, messages and check-in/check-out sequence. |
| [specs/ble/security.md](specs/ble/security.md) | Keys, signed tickets and receipts, replay protection and revocation. |
| [specs/ble/advertising-and-discovery.md](specs/ble/advertising-and-discovery.md) | Advertising payload and how the app finds a terminal. |
| [specs/ble/recovery-and-sync.md](specs/ble/recovery-and-sync.md) | Failure cases, offline operation and receipt synchronization. |

## Other documentation in the repository

| Location | Content |
|---|---|
| [`../README.md`](../README.md) | Project overview and quick start. |
| `../<component>/README.md` | How to install, run, test and work on one component: [backend](../backend/README.md), [web](../web/README.md), [mobile](../mobile/README.md), [terminal](../terminal/firmware/README.md), [database](../database/README.md), [tools](../tools/ble-ref/README.md). |
| [`../.github/`](../.github/CONTRIBUTING.md) | Contribution workflow and branch, commit and issue conventions. |

## Project report

```text
report/
├── build.ps1          # build on Windows
├── build.sh           # build on Linux and macOS
├── chapters/          # one Markdown file per chapter
├── assets/            # figures used in the report
├── references.bib     # bibliography
├── config/
│   ├── pandoc.yaml    # PDF settings and chapter order
│   ├── metadata.yaml  # title, authors, date, abstract and layout
│   └── filters/       # Lua filters for layout and internal links
└── output/            # generated PDF (ignored by Git)
```

### Requirements

- [Pandoc](https://pandoc.org/) 3.x
- A TeX distribution with `xelatex`, such as MiKTeX or TeX Live
- The TeX Gyre Heros and TeX Gyre Cursor fonts (included in common TeX distributions)

`pandoc` and `xelatex` must be on the `PATH`.

### Build

From the repository root, on Windows:

```powershell
.\docs\report\build.ps1
```

On Linux or macOS:

```sh
sh docs/report/build.sh
```

The PDF is written to `docs/report/output/IIP_BLE_Booking_System.pdf`. The build stops on any warning, for example a broken internal link.

### Editing the report

- The chapter order is set in `report/config/pandoc.yaml`. A new chapter file must be added there.
- The title, authors, date and abstract are in `report/config/metadata.yaml`.
- Sources go into `report/references.bib` and are cited as `[@key]`.
- Images go into `report/assets/` and are referenced relative to the chapter, for example `![Caption](../assets/architecture.png)`.
- Links between chapters use the file name and an anchor, for example `[Methods](04-methods.md#methods)`. In the PDF they become internal links.
- Detailed content belongs in the technical documentation. The report summarizes and links to it.

## Writing guidelines

- Write in English.
- Use lowercase file names with hyphens, for example `data-model.md`.
- Put images in an `assets/` folder next to the document that uses them. Keep editable sources, such as Mermaid `.mmd` files, next to their exported images.
- Each topic lives in one place. Link to it instead of copying it.
- When a document is added, moved or renamed, update this README.
