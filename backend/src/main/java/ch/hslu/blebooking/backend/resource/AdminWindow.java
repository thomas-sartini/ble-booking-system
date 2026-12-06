package ch.hslu.blebooking.backend.resource;

import java.time.DayOfWeek;
import java.time.LocalTime;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * A weekly window with the role it is for, in local time of the booking zone (admin view).
 *
 * @param permittedRole {@code STUDENT} or {@code STAFF}
 */
public record AdminWindow(
		DayOfWeek dayOfWeek,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm") LocalTime start,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm") LocalTime end,
		String permittedRole) {
}
