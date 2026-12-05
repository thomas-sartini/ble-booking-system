/**
 * Signed tickets that the smartphone presents at the terminal (docs/api/ble-protocol.md §6, §12.2) and the signed
 * terminal updates the app carries to the terminal; the upload of signed terminal receipts (§12.3, §13.1), which the
 * booking module stores.
 */
@ApplicationModule(allowedDependencies = { "audit", "common", "booking", "device", "resource", "user" })
package ch.hslu.blebooking.backend.ticket;

import org.springframework.modulith.ApplicationModule;
