package ch.hslu.blebooking.backend.booking.internal;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import ch.hslu.blebooking.backend.booking.TimeQuality;

/** Stores {@link TimeQuality} as its one-letter code in receipt.time_quality. */
@Converter
class TimeQualityConverter implements AttributeConverter<TimeQuality, String> {

	@Override
	public String convertToDatabaseColumn(TimeQuality quality) {
		return quality == null ? null : quality.code();
	}

	@Override
	public TimeQuality convertToEntityAttribute(String code) {
		return code == null ? null : TimeQuality.ofCode(code);
	}

}
