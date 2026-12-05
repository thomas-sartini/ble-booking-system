package ch.hslu.blebooking.backend.ticket.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import ch.hslu.blebooking.backend.common.MutableClock;

/** 30 receipt uploads per user and sliding minute (docs/api/ble-protocol.md §12.3). */
class UploadRateLimiterTest {

	private static final Instant T0 = Instant.parse("2027-03-01T09:00:00Z");

	private final MutableClock clock = new MutableClock(T0);
	private final UploadRateLimiter limiter = new UploadRateLimiter(clock);

	@Test
	void thirtyRequestsPerMinuteAndUser() {
		for (int i = 0; i < 30; i++) {
			assertThat(limiter.tryAcquire(1)).as("request %d", i + 1).isTrue();
		}
		assertThat(limiter.tryAcquire(1)).isFalse();
		// other users have their own limit
		assertThat(limiter.tryAcquire(2)).isTrue();
	}

	@Test
	void theWindowSlides() {
		for (int i = 0; i < 20; i++) {
			assertThat(limiter.tryAcquire(1)).isTrue();
		}
		clock.set(T0.plusSeconds(30));
		for (int i = 0; i < 10; i++) {
			assertThat(limiter.tryAcquire(1)).isTrue();
		}
		assertThat(limiter.tryAcquire(1)).isFalse();

		// one minute after the first 20 they no longer count, the 10 from second 30 still do
		clock.set(T0.plus(Duration.ofMinutes(1)));
		for (int i = 0; i < 20; i++) {
			assertThat(limiter.tryAcquire(1)).isTrue();
		}
		assertThat(limiter.tryAcquire(1)).isFalse();
	}

	@Test
	void refusedRequestsDoNotCount() {
		for (int i = 0; i < 30; i++) {
			limiter.tryAcquire(1);
		}
		clock.set(T0.plusSeconds(59));
		for (int i = 0; i < 100; i++) {
			assertThat(limiter.tryAcquire(1)).isFalse();
		}
		clock.set(T0.plusSeconds(61));
		assertThat(limiter.tryAcquire(1)).isTrue();
	}

}
