package ch.hslu.blebooking.backend.invoice.internal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;
import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.booking.BookingFinished;
import ch.hslu.blebooking.backend.booking.BookingService;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.OwnedBooking;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.invoice.InvoiceStatus;
import ch.hslu.blebooking.backend.invoice.InvoiceDto;
import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;
import ch.hslu.blebooking.backend.user.UserManagementService;

@Service
class InvoiceApplicationService {
	private static final ZoneId INVOICE_ZONE = ZoneId.of("Europe/Zurich");
	private static final BigDecimal MINIMUM_QR_AMOUNT = new BigDecimal("0.01");

	private final InvoiceRepository invoices;
	private final BookingService bookings;
	private final UserManagementService users;
	private final AuditTrail audit;
	private final InvoicePdfGenerator pdf;
	private final MailService mail;
	private final JsonMapper json;
	private final Clock clock;
	private final JdbcTemplate jdbc;
	private final ApplicationEventPublisher events;

	InvoiceApplicationService(InvoiceRepository invoices, BookingService bookings, UserManagementService users,
			AuditTrail audit, InvoicePdfGenerator pdf, MailService mail, JsonMapper json, Clock clock,
			JdbcTemplate jdbc, ApplicationEventPublisher events) {
		this.invoices = invoices;
		this.bookings = bookings;
		this.users = users;
		this.audit = audit;
		this.pdf = pdf;
		this.mail = mail;
		this.json = json;
		this.clock = clock;
		this.jdbc = jdbc;
		this.events = events;
	}

	void sendNewInvoiceMail(long invoiceId) {
		invoices.findById(invoiceId).ifPresent(invoice -> sendMail(invoice, "Neue Rechnung",
				"Ihre Rechnung " + invoice.getInvoiceNumber() + " ist verfügbar unter " + webBaseUrl() + "/invoices"));
	}

	@Transactional
	Optional<Invoice> create(BookingFinished event) {
		if (event.status() != BookingStatus.COMPLETED && event.status() != BookingStatus.NO_SHOW) {
			return Optional.empty();
		}
		jdbc.execute((ConnectionCallback<Void>) connection -> {
			try (var statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
				statement.setLong(1, event.bookingId());
				statement.execute();
			}
			return null;
		});
		if (invoices.existsByBookingId(event.bookingId())) {
			return Optional.empty();
		}
		OwnedBooking owned = bookings.findById(event.bookingId()).orElse(null);
		if (owned == null || owned.booking().status() == BookingStatus.CANCELLED) {
			return Optional.empty();
		}
		BookingDto booking = owned.booking();
		BigDecimal lockedPrice = new BigDecimal(booking.price());
		Instant bookedStart = booking.start().toInstant();
		Instant bookedEnd = booking.end().toInstant();
		Instant actualStart = event.actualStart();
		Instant actualEnd = event.actualEnd();
		boolean noShow = event.status() == BookingStatus.NO_SHOW;
		InvoicePricing.Breakdown breakdown = InvoicePricing.calculate(lockedPrice, bookedStart, bookedEnd, actualStart,
				actualEnd, event.endReason(), noShow);
		BigDecimal total = breakdown.total();
		if (total.compareTo(MINIMUM_QR_AMOUNT) < 0) {
			audit.record(new AuditEntry(null, "INVOICE_SKIPPED", "BOOKING", event.bookingId(), AuditOutcome.SUCCESS,
					Map.of("bookingId", event.bookingId(), "reason", "zero amount")));
			return Optional.empty();
		}
		LocalDate invoiceDate = LocalDate.now(clock.withZone(INVOICE_ZONE));
		long sequence = invoices.nextInvoiceNumber();
		String number = "RE-" + invoiceDate.getYear() + "-" + String.format("%06d", sequence);
		BillReference reference = BillReference.forInvoice(number);
		Map<String, Object> calculation = new LinkedHashMap<>();
		calculation.put("ruleVersion", "FR-06.02-v1");
		calculation.put("lockedPrice", lockedPrice);
		calculation.put("hourlyPrice", breakdown.hourlyPrice());
		calculation.put("bookedStart", bookedStart);
		calculation.put("bookedEnd", bookedEnd);
		calculation.put("actualStart", actualStart);
		calculation.put("actualEnd", actualEnd);
		calculation.put("endReason", event.endReason() == null ? null : event.endReason().name());
		calculation.put("noShow", noShow);
		calculation.put("bookedMinutes", java.time.Duration.between(bookedStart, bookedEnd).toMinutes());
		calculation.put("usageMinutes", breakdown.usageMinutes());
		calculation.put("overtimeMinutes", breakdown.overtimeMinutes());
		calculation.put("overtimeFactor", breakdown.overtimeFactor());
		calculation.put("noShowFactor", breakdown.noShowFactor());
		calculation.put("graceMinutes", breakdown.graceMinutes());
		calculation.put("missingCheckoutFee", breakdown.missingCheckoutFee());
		calculation.put("positions", breakdown.positions());
		calculation.put("total", breakdown.total());
		String calculationJson = json.writeValueAsString(calculation);
		Invoice invoice = new Invoice(number, event.bookingId(), owned.ownerId(), total, calculationJson,
				reference.reference(), invoiceDate.plusDays(30));
		var user = users.getUserById(owned.ownerId()).orElse(null);
		String customer = user == null ? "Kunde" : (user.firstName() + " " + user.lastName()).trim();
		String email = user == null ? "" : user.email();
		invoice.setPdfData(pdf.generate(invoice, customer, email,
				booking.resource() == null ? "Ressource" : booking.resource().name(), bookedStart, bookedEnd,
				actualStart, actualEnd, noShow, breakdown));
		invoices.saveAndFlush(invoice);
		audit.record(new AuditEntry(null, "INVOICE_CREATED", "INVOICE", invoice.getId(), AuditOutcome.SUCCESS,
				Map.of("bookingId", event.bookingId(), "invoiceNumber", number)));
		events.publishEvent(new InvoiceCreated(invoice.getId()));
		return Optional.of(invoice);
	}

	@Transactional(readOnly = true)
	List<InvoiceDto> own(long userId) {
		return invoices.findByUserIdOrderByCreatedAtDesc(userId).stream().map(invoice -> toDto(invoice, false)).toList();
	}

	@Transactional(readOnly = true)
	InvoiceDto findOwn(long id, long userId, boolean admin) {
		Invoice invoice = (admin ? invoices.findById(id) : invoices.findByIdAndUserId(id, userId))
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Invoice not found"));
		return toDto(invoice, false);
	}

	@Transactional(readOnly = true)
	byte[] pdfData(long id, long userId, boolean admin) {
		Invoice invoice = (admin ? invoices.findById(id) : invoices.findByIdAndUserId(id, userId))
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Invoice not found"));
		return invoice.getPdfData();
	}

	@Transactional(readOnly = true)
	Page<InvoiceDto> adminList(InvoiceStatus status, Long userId, Pageable pageable) {
		Page<Invoice> result;
		String statusValue = status == null ? null : status.name();
		if (statusValue != null && userId != null) {
			result = invoices.findByStatusAndUserId(statusValue, userId, pageable);
		} else if (statusValue != null) {
			result = invoices.findByStatus(statusValue, pageable);
		} else if (userId != null) {
			result = invoices.findByUserId(userId, pageable);
		} else {
			result = invoices.findAll(pageable);
		}
		return result.map(invoice -> toDto(invoice, true));
	}

	@Transactional
	InvoiceDto changeStatus(long id, InvoiceStatus status, long actorId) {
		Invoice invoice = invoices.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Invoice not found"));
		Instant now = clock.instant();
		invoice.changeStatus(status.name(), actorId, now);
		audit.record(new AuditEntry(actorId, "INVOICE_STATUS_CHANGED", "INVOICE", id, AuditOutcome.SUCCESS,
				Map.of("status", status.name())));
		Invoice saved = invoices.save(invoice);
		events.publishEvent(new InvoiceStatusChanged(id, status));
		return toDto(saved, false);
	}

	private InvoiceDto toDto(Invoice invoice, boolean includeUser) {
		BookingDto booking = bookings.findById(invoice.getBookingId()).map(OwnedBooking::booking).orElse(null);
		var user = includeUser ? users.getUserById(invoice.getUserId()).orElse(null) : null;
		return InvoiceMapper.toDto(invoice, booking, user, json);
	}

	void sendStatusMail(long invoiceId, InvoiceStatus status) {
		invoices.findById(invoiceId).ifPresent(invoice -> sendMail(invoice, "Rechnungsstatus geändert",
				"Der Status der Rechnung " + invoice.getInvoiceNumber() + " wurde auf " + status.name()
						+ " gesetzt. " + webBaseUrl() + "/invoices"));
	}

	private void sendMail(Invoice invoice, String subject, String body) {
		users.getUserById(invoice.getUserId()).ifPresent(user -> mail.send(new MailMessage("INVOICE", user.email(), subject, body)));
	}

	@org.springframework.beans.factory.annotation.Value("${app.web.base-url}")
	private String webBaseUrlValue;

	private String webBaseUrl() {
		return webBaseUrlValue;
	}
}
