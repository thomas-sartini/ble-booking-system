# Billing

When a booking ends, the backend calculates the price from the actual usage and creates an invoice with a Swiss QR bill. This document specifies the pricing rules, the invoice and its status, and the PDF.

## When an invoice is created

| Booking ends as | Invoice |
|---|---|
| `COMPLETED` (check-out, automatic end or missing check-out) | Yes |
| `NO_SHOW` (no check-in until the booked end) | Yes |
| `CANCELLED` | No |

The invoice is created automatically by the event `BookingFinished` after the booking's final status has been saved. Each booking gets at most one invoice: the database allows only one invoice per booking, and a lock per booking prevents two invoices from being created at the same time. If the total is CHF 0.00, no invoice is created, because a QR bill requires at least CHF 0.01; this is recorded in the audit log as `INVOICE_SKIPPED`.

A booking can finish a second time: if the CHECK_IN receipt reaches the backend only after the booking was marked `NO_SHOW`, the booking is checked in late and ends later as `COMPLETED`. The existing invoice is then recalculated. If it is still `DUE`, it keeps its number, reference and due date, gets the new amount, calculation and PDF, and the user receives an email (`INVOICE_CORRECTED`). If it is already `PENDING` or `PAID`, or the new amount is below CHF 0.01, it is not changed and is flagged for an admin in the audit log (`INVOICE_CORRECTION_REQUIRED`, outcome `WARNING`).

## Pricing rules

The **hourly rate** is derived from the price fixed when the booking was made (`locked_price` ÷ booked duration). Later price changes of the resource do not affect existing bookings.

| End reason | Calculation |
|---|---|
| `CHECK_OUT` or `AUTO_END` | **Usage:** from the actual start, at the earliest the booked start, to the actual end, at most until the booked end, rounded up to started 15 minutes × hourly rate. **Overtime:** if the actual end is more than 5 minutes after the booked end, the whole time after the booked end is charged, rounded up to started 15 minutes × hourly rate × 1.5. |
| `MISSING_CHECKOUT` (no check-out 24 h after the end) | Booked price + fixed fee of CHF 50.00 |
| `NO_SHOW` | 50 % of the booked price |

The total is rounded to CHF 0.05 (Swiss cash rounding, half up). The rounding appears as its own position, so the positions always add up to the total.

**Examples** at CHF 60.00 per hour, booked for one hour:

| Case | Positions | Total |
|---|---|---|
| Used 6 minutes | Usage 15 min | CHF 15.00 |
| Used the full hour, returned 4 min late | Usage 60 min (within the grace period) | CHF 60.00 |
| Used the full hour, returned 6 min late | Usage 60 min + overtime 15 min × 1.5 | CHF 82.50 |
| No check-out | Booked price + fee | CHF 110.00 |
| No-show | 50 % | CHF 30.00 |

## Invoice

| Field | Rule |
|---|---|
| Number | `RE-<year>-<6-digit sequence>`, for example `RE-2026-000001`, from a database sequence |
| Date and due date | Invoice date in `Europe/Zurich`; due 30 days later |
| Positions | Kind (`USAGE`, `OVERTIME`, `NO_SHOW`, `BOOKED_USAGE`, `MISSING_CHECKOUT_FEE`, `ROUNDING`), label, minutes, rate and amount |
| Calculation | All inputs (times, rates, factors, rule parameters) are stored as JSON with the invoice, so every amount can be traced later |
| PDF | Created once and stored in the database; later changes to the resource or the rules do not change an existing invoice |

### Status

```mermaid
stateDiagram-v2
    [*] --> DUE : invoice created
    DUE --> PENDING : payment announced
    PENDING --> PAID : payment received
    DUE --> PAID : payment received
```

Payments are not processed by the system. An admin sets the status in the web app; the time and the admin are stored, and the change is written to the audit log (`INVOICE_STATUS_CHANGED`). The user receives an email when an invoice is created and when its status changes.

## PDF and Swiss QR bill

The invoice is an A4 PDF with the HSLU logo, the creditor address, the booking (resource, booked and actual times), the positions and the total. The bottom of the page contains the payment part of the Swiss QR bill:

- Creditor address in structured form (type S), configured through the `APP_INVOICE_CREDITOR_*` variables.
- IBAN: a sample IBAN in the prototype; no real HSLU account is used.
- Reference: creditor reference (SCOR, ISO 11649) derived from the invoice number, so a payment can be matched to its invoice.
- Debtor: left empty, to be filled in by the payer.

The QR bill is generated with the library *qrbill-generator*, which validates the data against the Swiss payment standards; the PDF is created with Apache PDFBox.

## API

| Endpoint | Purpose |
|---|---|
| `GET /invoices`, `GET /invoices/{id}` | Own invoices, newest first, with positions and booking times |
| `GET /invoices/{id}/pdf` | PDF; invoices of other users answer `404` |
| `GET /admin/invoices` | All invoices, filtered by status and user, paged |
| `PATCH /admin/invoices/{id}` | `{ "status": "PAID" }` |

Amounts are returned as strings with two decimal places. See the [REST API](rest-api.md) for conventions and errors.
