-- BLE receipts and booking lifecycle (docs/api/ble-protocol.md §9.6, §13.1, §13.2, §13.6).

-- -------------------------------------------------------------------------
-- 1. Receipts from before this migration
-- -------------------------------------------------------------------------
-- V1 receipts have none of the new mandatory fields (event number, device key, time quality, raw signed JSON), and
-- their signatures were never checked against a terminal key. Filling the gaps with made-up values would mix
-- unverifiable rows into the ack calculation and the conflict list. They are moved unchanged to an archive table that
-- stays linked to its booking and terminal, so nothing is lost and the receipt table only holds receipts as in §9.6.
CREATE TABLE receipt_v1_archive (
    id UUID PRIMARY KEY,
    booking_id BIGINT NOT NULL REFERENCES booking(id) ON DELETE CASCADE,
    terminal_id BIGINT NOT NULL REFERENCES terminal(id) ON DELETE CASCADE,
    ticket_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL,
    receipt_time TIMESTAMPTZ NOT NULL,
    signature VARCHAR(255) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    archived_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO receipt_v1_archive (id, booking_id, terminal_id, ticket_id, type, receipt_time, signature, received_at)
SELECT id, booking_id, terminal_id, ticket_id, type, receipt_time, signature, received_at FROM receipt;

DELETE FROM receipt;

-- -------------------------------------------------------------------------
-- 2. Receipt table as in §13.6
-- -------------------------------------------------------------------------
ALTER TABLE receipt DROP COLUMN ticket_id;

ALTER TABLE receipt
    ADD COLUMN ticket_jti UUID,
    ADD COLUMN event_number BIGINT NOT NULL,
    ADD COLUMN operation_id UUID,
    ADD COLUMN device_key_id VARCHAR(22) NOT NULL,
    ADD COLUMN time_quality CHAR(1) NOT NULL,
    ADD COLUMN raw JSONB NOT NULL,
    ADD COLUMN conflict_reason VARCHAR(30),
    ADD COLUMN conflict_resolved_at TIMESTAMPTZ;

-- sig: b64u of 64 bytes (§3.2, §9.6)
ALTER TABLE receipt ALTER COLUMN signature TYPE VARCHAR(86);

ALTER TABLE receipt
    ADD CONSTRAINT receipt_type_check CHECK (type IN ('CHECK_IN', 'CHECK_OUT', 'AUTO_END')),
    ADD CONSTRAINT receipt_time_quality_check CHECK (time_quality IN ('T', 'U')),
    -- the terminal counts events from 1; ack 0 means "nothing stored" (§6.2, §13.1 step 5)
    ADD CONSTRAINT receipt_event_number_check CHECK (event_number >= 1),
    -- jti only on CHECK_IN, op "-" only on AUTO_END (§9.6)
    ADD CONSTRAINT receipt_ticket_jti_check CHECK ((ticket_jti IS NOT NULL) = (type = 'CHECK_IN')),
    ADD CONSTRAINT receipt_operation_id_check CHECK ((operation_id IS NULL) = (type = 'AUTO_END')),
    ADD CONSTRAINT receipt_conflict_resolved_check CHECK (conflict_resolved_at IS NULL OR conflict_reason IS NOT NULL),
    -- one event per terminal and event number (§13.1 step 3); also serves the ack query per terminal
    ADD CONSTRAINT receipt_terminal_event_unique UNIQUE (terminal_id, event_number);

-- Applying a receipt to its booking reads the other receipts of that booking (OUT_OF_ORDER, §13.2).
CREATE INDEX idx_receipt_booking_id ON receipt (booking_id);
-- GET /admin/receipt-conflicts?status=OPEN (§12.4)
CREATE INDEX idx_receipt_open_conflicts ON receipt (received_at)
    WHERE conflict_reason IS NOT NULL AND conflict_resolved_at IS NULL;

-- -------------------------------------------------------------------------
-- 3. Booking lifecycle (§13.2, §13.3)
-- -------------------------------------------------------------------------
ALTER TABLE booking
    ADD COLUMN actual_start TIMESTAMPTZ,
    ADD COLUMN actual_end TIMESTAMPTZ,
    ADD COLUMN end_reason VARCHAR(20);

-- Existing rows have no actual times and no end reason, so both checks hold for them. The status values are the
-- names of BookingStatus, which the application has always written; NO_SHOW is new (§13.6).
ALTER TABLE booking
    ADD CONSTRAINT booking_status_check
        CHECK (status IN ('BOOKED', 'CHECKED_IN', 'COMPLETED', 'CANCELLED', 'NO_SHOW')),
    ADD CONSTRAINT booking_end_reason_check
        CHECK (end_reason IN ('CHECK_OUT', 'AUTO_END', 'MISSING_CHECKOUT')),
    -- every transition to COMPLETED sets actual_end and end_reason together (§13.2, §13.3)
    ADD CONSTRAINT booking_actual_end_check CHECK ((actual_end IS NULL) = (end_reason IS NULL));

-- The jobs of §13.3 look for BOOKED / CHECKED_IN bookings whose end has passed.
CREATE INDEX idx_booking_status_end ON booking (status, end_time) WHERE status IN ('BOOKED', 'CHECKED_IN');
