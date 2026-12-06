package ch.hslu.blebooking.backend.resource;

/**
 * The current terminal of a resource in the admin view: the one that is not REMOVED (at most one, D-S8).
 *
 * @param id     {@code tid}
 * @param status ACTIVE or INACTIVE
 */
public record AdminResourceTerminal(long id, TerminalStatus status) {
}
