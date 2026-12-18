/**
 * Signed tickets that the smartphone presents at the terminal (docs/specs/ble/protocol.md) and the signed
 * terminal updates the app carries to the terminal; the upload of signed terminal receipts, which the
 * booking module stores.
 */
@ApplicationModule(allowedDependencies = { "audit", "common", "booking", "device", "resource", "user" })
package ch.hslu.blebooking.backend.ticket;

import org.springframework.modulith.ApplicationModule;
