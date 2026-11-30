package ch.hslu.blebooking.backend.device;

/**
 * Result of a registration.
 *
 * @param device  the registered device
 * @param created {@code true} if it was registered now ({@code 201}), {@code false} if the caller had already
 *                registered this key ({@code 200}, idempotent)
 */
public record RegisteredDevice(DeviceDto device, boolean created) {
}
