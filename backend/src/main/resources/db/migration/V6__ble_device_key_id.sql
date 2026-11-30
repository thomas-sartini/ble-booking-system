-- BLE device key ID (docs/api/ble-protocol.md §3.1, §13.6):
-- key_id = b64u(SHA-256(publicKey65)[0..16]), 22 chars, unique over all devices of all users.
ALTER TABLE device ADD COLUMN key_id VARCHAR(22);

-- Rows from before this migration were never checked as P-256 points, so they cannot be trusted for tickets.
-- They get a placeholder key ID that can never be a real dkid (real ones have exactly 22 chars) and are revoked.
-- The app registers a new key when it sees its device revoked (§5).
UPDATE device
SET key_id = 'legacy-' || id,
    revoked_at = COALESCE(revoked_at, NOW())
WHERE key_id IS NULL;

ALTER TABLE device ALTER COLUMN key_id SET NOT NULL;
ALTER TABLE device ADD CONSTRAINT device_key_id_unique UNIQUE (key_id);

-- GET /devices and the active-device limit (§12.1, D-S11) read the devices of one user.
CREATE INDEX idx_device_user_id ON device (user_id);
