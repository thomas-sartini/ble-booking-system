/**
 * Shared parts: security configuration, central error handling and the BLE protocol crypto (keys, encodings, ES256 JWS).
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN)
package ch.hslu.blebooking.backend.common;

import org.springframework.modulith.ApplicationModule;
