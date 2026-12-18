package ch.hslu.blebooking.backend.common.config;

import java.time.Duration;
import java.time.ZoneId;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Booking rules from the API contract (docs/specs/api/rest-api.md).
 *
 * @param zone         time zone of the bookable windows
 * @param slotMinutes  slot size in minutes
 * @param maxDuration  longest allowed booking
 * @param horizon      how far ahead a booking may start
 * @param maxQueryDays most dates per availability request, both ends inclusive
 */
@ConfigurationProperties("app.booking")
public record BookingProperties(ZoneId zone, int slotMinutes, Duration maxDuration, Duration horizon,
		int maxQueryDays) {
}
