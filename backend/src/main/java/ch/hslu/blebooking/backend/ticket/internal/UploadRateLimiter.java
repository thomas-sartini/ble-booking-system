package ch.hslu.blebooking.backend.ticket.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * At most {@value #LIMIT} receipt uploads per user in any {@link #WINDOW} (docs/api/ble-protocol.md §12.3).
 * <p>
 * Sliding log per user: the times of the allowed requests of the last minute. A refused request is not counted, so a
 * client that keeps retrying gets through again one minute after its oldest counted request. In memory, per backend
 * instance; the project runs one instance.
 */
@Component
class UploadRateLimiter {

	static final int LIMIT = 30;
	static final Duration WINDOW = Duration.ofMinutes(1);

	private final Map<Long, Deque<Instant>> requests = new ConcurrentHashMap<>();
	private final Clock clock;

	UploadRateLimiter(Clock clock) {
		this.clock = clock;
	}

	/** Counts a request of the user and answers whether it is allowed. */
	boolean tryAcquire(long userId) {
		Instant now = clock.instant();
		Instant windowStart = now.minus(WINDOW);
		boolean[] allowed = new boolean[1];
		requests.compute(userId, (id, times) -> {
			Deque<Instant> log = times == null ? new ArrayDeque<>() : times;
			while (!log.isEmpty() && !log.peekFirst().isAfter(windowStart)) {
				log.pollFirst();
			}
			allowed[0] = log.size() < LIMIT;
			if (allowed[0]) {
				log.addLast(now);
			}
			return log.isEmpty() ? null : log;
		});
		return allowed[0];
	}

}
