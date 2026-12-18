package ch.hslu.blebooking.backend.booking.internal;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs the booking expiry job (docs/specs/ble/recovery-and-sync.md) every {@code app.booking.expiry.interval} (default
 * 5 min), each run after the previous one has finished. Off with {@code app.booking.expiry.enabled=false}; the tests
 * switch it off and call {@link BookingExpiryJob#run()} themselves.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.booking.expiry.enabled", havingValue = "true", matchIfMissing = true)
class BookingExpiryScheduling {

	private final BookingExpiryJob job;

	BookingExpiryScheduling(BookingExpiryJob job) {
		this.job = job;
	}

	@Scheduled(fixedDelayString = "${app.booking.expiry.interval:PT5M}",
			initialDelayString = "${app.booking.expiry.interval:PT5M}")
	void run() {
		job.run();
	}

}
