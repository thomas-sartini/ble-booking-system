/**
 * The users' smartphones and their public keys: registration, listing and revocation
 * (docs/api/ble-protocol.md §12.1) and a lookup of active devices for other modules ({@link DeviceDirectory}).
 */
@ApplicationModule(allowedDependencies = { "audit", "common", "user" })
package ch.hslu.blebooking.backend.device;

import org.springframework.modulith.ApplicationModule;
