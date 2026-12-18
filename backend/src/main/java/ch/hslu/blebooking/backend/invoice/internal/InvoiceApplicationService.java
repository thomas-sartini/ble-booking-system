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
		invoices.findById(invoiceId).ifPresent(invoice -> sendMail(invoice, "New invoice",
				"Your invoice " + invoice.getInvoiceNumber() + " is available at " + webBaseUrl() + "/invoices"));
	}

	/**
	 * Creates the invoice of a finished booking, or corrects it when the booking finishes a second time. That happens
	 * when a CHECK_IN receipt reaches the backend only after the booking was marked NO_SHOW (LATE_SYNC, ble-protocol
	 * §13.2): the booking becomes CHECKED_IN and later COMPLETED, so the no-show invoice must give way to the usage.
	 */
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
		OwnedBooking owned = bookings.findById(event.bookingId()).orElse(null);
		if (owned == null || owned.booking().status() == BookingStatus.CANCELLED) {
			return Optional.empty();
		}
		Billing billing = bill(owned.booking(), event);
		Optional<Invoice> existing = invoices.findByBookingId(event.bookingId());
		if (existing.isPresent()) {
			correct(existing.get(), owned, billing);
			return Optional.empty();
		}
		BigDecimal total = billing.breakdown().total();
		if (total.compareTo(MINIMUM_QR_AMOUNT) < 0) {
			audit.record(new AuditEntry(null, "INVOICE_SKIPPED", "BOOKING", event.bookingId(), AuditOutcome.SUCCESS,
					Map.of("bookingId", event.bookingId(), "reason", "zero amount")));
			return Optional.empty();
		}
		LocalDate invoiceDate = LocalDate.now(clock.withZone(INVOICE_ZONE));
		long sequence = invoices.nextInvoiceNumber();
		String number = "RE-" + invoiceDate.getYear() + "-" + String.format("%06d", sequence);
		BillReference reference = BillReference.forInvoice(number);
		Invoice invoice = new Invoice(number, event.bookingId(), owned.ownerId(), total, billing.calculationJson(),
				reference.reference(), invoiceDate.plusDays(30));
		invoice.setPdfData(renderPdf(invoice, owned, billing));
		invoices.saveAndFlush(invoice);
		audit.record(new AuditEntry(null, "INVOICE_CREATED", "INVOICE", invoice.getId(), AuditOutcome.SUCCESS,
				Map.of("bookingId", event.bookingId(), "invoiceNumber", number)));
		events.publishEvent(new InvoiceCreated(invoice.getId()));
		return Optional.of(invoice);
	}

	/**
	 * Brings an existing invoice in line with a booking that finished again. A DUE invoice gets the new amount,
	 * calculation and PDF under its number, and the owner an email (INVOICE_CORRECTED). An invoice that is already
	 * PENDING or PAID, or a new amount below the QR-bill minimum, is left as it is and flagged for an admin
	 * (INVOICE_CORRECTION_REQUIRED, WARNING), because money may already have moved.
	 */
	private void correct(Invoice invoice, OwnedBooking owned, Billing billing) {
		BigDecimal oldTotal = invoice.getFinalPrice();
		BigDecimal newTotal = billing.breakdown().total();
		// compared as JSON trees: PostgreSQL stores jsonb with its own key order and spacing
		if (json.readTree(billing.calculationJson()).equals(json.readTree(invoice.getCalculationJson()))) {
			return; // the same result again, e.g. a redelivered event
		}
		Map<String, Object> details = Map.of("bookingId", invoice.getBookingId(), "invoiceNumber",
				invoice.getInvoiceNumber(), "oldTotal", oldTotal.toPlainString(), "newTotal", newTotal.toPlainString());
		if (!"DUE".equals(invoice.getStatus()) || newTotal.compareTo(MINIMUM_QR_AMOUNT) < 0) {
			audit.record(new AuditEntry(null, "INVOICE_CORRECTION_REQUIRED", "INVOICE", invoice.getId(),
					AuditOutcome.WARNING, details));
			return;
		}
		invoice.correct(newTotal, billing.calculationJson());
		invoice.setPdfData(renderPdf(invoice, owned, billing));
		invoices.saveAndFlush(invoice);
		audit.record(new AuditEntry(null, "INVOICE_CORRECTED", "INVOICE", invoice.getId(), AuditOutcome.SUCCESS,
				details));
		events.publishEvent(new InvoiceCorrected(invoice.getId()));
	}

	/** The amounts of a finished booking and the calculation stored with its invoice. */
	private record Billing(InvoicePricing.Breakdown breakdown, String calculationJson, Instant bookedStart,
			Instant bookedEnd, Instant actualStart, Instant actualEnd, boolean noShow) {
	}

	private Billing bill(BookingDto booking, BookingFinished event) {
		BigDecimal lockedPrice = new BigDecimal(booking.price());
		Instant bookedStart = booking.start().toInstant();
		Instant bookedEnd = booking.end().toInstant();
		Instant actualStart = event.actualStart();
		Instant actualEnd = event.actualEnd();
		boolean noShow = event.status() == BookingStatus.NO_SHOW;
		InvoicePricing.Breakdown breakdown = InvoicePricing.calculate(lockedPrice, bookedStart, bookedEnd, actualStart,
				actualEnd, event.endReason(), noShow);
		Map<String, Object> calculation = new LinkedHashMap<>();
		calculation.put("ruleVersion", "FR-06.02-v2");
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
		return new Billing(breakdown, json.writeValueAsString(calculation), bookedStart, bookedEnd, actualStart,
				actualEnd, noShow);
	}

	private byte[] renderPdf(Invoice invoice, OwnedBooking owned, Billing billing) {
		BookingDto booking = owned.booking();
		var user = users.getUserById(owned.ownerId()).orElse(null);
		String customer = user == null ? "Kunde" : (user.firstName() + " " + user.lastName()).trim();
		String email = user == null ? "" : user.email();
		return pdf.generate(invoice, customer, email,
				booking.resource() == null ? "Resource" : booking.resource().name(), billing.bookedStart(),
				billing.bookedEnd(), billing.actualStart(), billing.actualEnd(), billing.noShow(), billing.breakdown());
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

	void sendCorrectedMail(long invoiceId) {
		invoices.findById(invoiceId).ifPresent(invoice -> sendMail(invoice, "Invoice corrected",
				"Your invoice " + invoice.getInvoiceNumber() + " was corrected after a late check-in from the terminal."
						+ " The new amount is CHF " + invoice.getFinalPrice().toPlainString() + ". " + webBaseUrl()
						+ "/invoices"));
	}

	void sendStatusMail(long invoiceId, InvoiceStatus status) {
		invoices.findById(invoiceId).ifPresent(invoice -> sendMail(invoice, "Invoice status changed",
				"The status of invoice " + invoice.getInvoiceNumber() + " was changed to " + status.name()
						+ ". " + webBaseUrl() + "/invoices"));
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
