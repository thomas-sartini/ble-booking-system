package ch.hslu.blebooking.backend.ticket;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Body of {@code POST /terminal-receipts} (docs/api/ble-protocol.md §12.3): 1–20 receipts as in §9.6. Each receipt is
 * kept as JSON, so it is checked on its own and stored as uploaded.
 */
public record ReceiptUploadRequest(List<JsonNode> receipts) {
}
