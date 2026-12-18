package ch.hslu.blebooking.backend.ticket;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Body of {@code POST /terminal-receipts} (docs/specs/api/rest-api.md): 1–20 terminal receipts. Each receipt is
 * kept as JSON, so it is checked on its own and stored as uploaded.
 */
public record ReceiptUploadRequest(List<JsonNode> receipts) {
}
