package ch.hslu.blebooking.backend.resource;

import java.time.Instant;

/**
 * Published when a resource becomes INACTIVE (FR-03.02). Delivered synchronously in the transaction of the status
 * change, so a listener can cancel the future bookings of the resource atomically with the change and report how many
 * it cancelled with {@link #reportCancelledBookings(int)}. If a listener fails, the status change is rolled back.
 */
public final class ResourceDeactivated {

	private final long resourceId;
	private final Instant at;
	private int cancelledBookings;

	public ResourceDeactivated(long resourceId, Instant at) {
		this.resourceId = resourceId;
		this.at = at;
	}

	public long resourceId() {
		return resourceId;
	}

	/** Bookings of this resource that start after this instant are removed. */
	public Instant at() {
		return at;
	}

	/** Called by a listener; the numbers of several listeners add up. */
	public void reportCancelledBookings(int count) {
		this.cancelledBookings += count;
	}

	public int cancelledBookings() {
		return cancelledBookings;
	}

}
