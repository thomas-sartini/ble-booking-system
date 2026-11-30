-- BLE terminals (docs/api/ble-protocol.md §12.4, §13.6, §15, D-S8):
-- status ACTIVE / INACTIVE / REMOVED, created_at, and at most one not-REMOVED terminal per resource, so a replacement
-- can be registered after the old terminal is REMOVED.

ALTER TABLE terminal ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT NOW();

-- Rows from before this migration were never registered through the admin API: their public key was never checked
-- as a P-256 point and they were never provisioned with a backend key. They are set to REMOVED (final), so no ticket
-- is issued for them; the admin registers the terminal again (§15.1). Their receipts stay linked.
UPDATE terminal SET status = 'REMOVED';

ALTER TABLE terminal ADD CONSTRAINT terminal_status_check CHECK (status IN ('ACTIVE', 'INACTIVE', 'REMOVED'));

ALTER TABLE terminal DROP CONSTRAINT terminal_resource_id_key;
CREATE UNIQUE INDEX terminal_resource_not_removed_unique ON terminal (resource_id) WHERE status <> 'REMOVED';
CREATE INDEX idx_terminal_resource_id ON terminal (resource_id);
