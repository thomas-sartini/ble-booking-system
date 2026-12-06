package ch.hslu.blebooking.backend.common.paging;

import java.time.Instant;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;

/**
 * Checks the paging and time range parameters of list endpoints. Invalid values are a {@code VALIDATION_ERROR}.
 */
public final class Paging {

	public static final int DEFAULT_SIZE = 20;
	public static final int MAX_SIZE = 100;

	private Paging() {
	}

	/** A page request; {@code page} must be ≥ 0 and {@code size} between 1 and {@value #MAX_SIZE}. */
	public static PageRequest request(int page, int size, Sort sort) {
		if (page < 0) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "page must not be negative.");
		}
		if (size < 1 || size > MAX_SIZE) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "size must be between 1 and " + MAX_SIZE + ".");
		}
		return PageRequest.of(page, size, sort);
	}

	/** Both bounds are optional; if both are given, {@code from} must not be after {@code to}. */
	public static void checkRange(Instant from, Instant to) {
		if (from != null && to != null && from.isAfter(to)) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "'from' must not be after 'to'.");
		}
	}

}
