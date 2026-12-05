package ch.hslu.blebooking.backend.resource;

import java.util.List;

/**
 * Terminal administration (docs/api/ble-protocol.md §12.4, §15). Only for admins; the controller enforces the role.
 * Errors are thrown as {@link ch.hslu.blebooking.backend.common.error.ApiException}.
 */
public interface TerminalAdministration {

	/**
	 * Registers an ACTIVE terminal and returns its provisioning bundle. Errors in this order:
	 * {@code VALIDATION_ERROR} (missing resource id, invalid key), {@code NOT_FOUND} (unknown resource),
	 * {@code TERMINAL_EXISTS} (the resource already has an ACTIVE or INACTIVE terminal, D-S8).
	 * @param adminUserId the admin, for the audit log (§13.5)
	 */
	ProvisioningBundle register(long adminUserId, RegisterTerminalRequest request);

	/** All terminals in any status, newest first. */
	List<TerminalDto> list();

	/**
	 * Changes the status. Allowed: ACTIVE ↔ INACTIVE, ACTIVE/INACTIVE → REMOVED, and the same status again (no
	 * change). REMOVED is final. {@code NOT_FOUND} for an unknown terminal, {@code VALIDATION_ERROR} for an unknown
	 * status or a forbidden transition.
	 * @param adminUserId the admin, for the audit log (§13.5)
	 */
	TerminalDto updateStatus(long adminUserId, long terminalId, UpdateTerminalStatusRequest request);

}
