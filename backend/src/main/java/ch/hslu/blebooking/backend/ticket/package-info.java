/**
 * Signed tickets that the smartphone presents at the terminal (docs/api/ble-protocol.md §6, §12.2) and the signed
 * terminal updates the app carries to the terminal.
 */
@ApplicationModule(allowedDependencies = { "common", "booking", "device", "resource", "user" })
package ch.hslu.blebooking.backend.ticket;

import org.springframework.modulith.ApplicationModule;
