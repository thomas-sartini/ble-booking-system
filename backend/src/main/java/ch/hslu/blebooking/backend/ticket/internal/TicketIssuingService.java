package ch.hslu.blebooking.backend.ticket.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.booking.BookingService;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.OwnedBooking;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.device.ActiveDevice;
import ch.hslu.blebooking.backend.device.DeviceDirectory;
import ch.hslu.blebooking.backend.resource.ActiveTerminal;
import ch.hslu.blebooking.backend.resource.TerminalDirectory;
import ch.hslu.blebooking.backend.ticket.IssueTicketRequest;
import ch.hslu.blebooking.backend.ticket.TerminalAckSource;
import ch.hslu.blebooking.backend.ticket.TerminalUpdateSigningService;
import ch.hslu.blebooking.backend.ticket.TerminalUpdateSigningService.SignedTerminalUpdate;
import ch.hslu.blebooking.backend.ticket.TicketIssuing;
import ch.hslu.blebooking.backend.ticket.TicketResponse;
import ch.hslu.blebooking.backend.ticket.TicketSigningService;
import ch.hslu.blebooking.backend.ticket.TicketSigningService.SignedTicket;
import ch.hslu.blebooking.backend.user.UserAuthService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Issues check-in tickets (docs/api/ble-protocol.md §12.2, D-S2, D-S3). Reads only through the public APIs of the
 * booking, device, resource and user modules; stores nothing. The current time is read once from the clock and used
 * for the window check and both signatures, so a ticket at the last second of the window is still valid.
 */
@Service
class TicketIssuingService implements TicketIssuing {

	private static final Logger log = LoggerFactory.getLogger(TicketIssuingService.class);

	/** The check-in window opens 10 min before the start and closes 10 min before the end (D-S3). */
	static final Duration WINDOW_MARGIN = Duration.ofMinutes(10);

	private final UserAuthService users;
	private final BookingService bookings;
	private final DeviceDirectory devices;
	private final TerminalDirectory terminals;
	private final TicketSigningService ticketSigner;
	private final TerminalUpdateSigningService updateSigner;
	private final TerminalAckSource acks;
	private final AuditTrail audit;
	private final Clock clock;

	TicketIssuingService(UserAuthService users, BookingService bookings, DeviceDirectory devices,
			TerminalDirectory terminals, TicketSigningService ticketSigner, TerminalUpdateSigningService updateSigner,
			TerminalAckSource acks, AuditTrail audit, Clock clock) {
		this.users = users;
		this.bookings = bookings;
		this.devices = devices;
		this.terminals = terminals;
		this.ticketSigner = ticketSigner;
		this.updateSigner = updateSigner;
		this.acks = acks;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Audited as TICKET_ISSUED (bookingId, deviceId, jti, exp) or TICKET_DENIED (bookingId, code), never with the
	 * ticket or a key (§13.5).
	 */
	@Override
	public TicketResponse issue(long bookingId, long userId, IssueTicketRequest request) {
		try {
			return checkAndIssue(bookingId, userId, request);
		}
		catch (ApiException e) {
			audit.record(new AuditEntry(userId, "TICKET_DENIED", "BOOKING", bookingId, AuditOutcome.FAILURE,
					Map.of("bookingId", bookingId, "code", e.code().name())));
			throw e;
		}
	}

	private TicketResponse checkAndIssue(long bookingId, long userId, IssueTicketRequest request) {
		Instant now = clock.instant();

		// 1. account still ACTIVE (an access token stays valid for up to 15 minutes after a deactivation)
		boolean active = users.findById(userId).map(u -> u.status() == UserStatus.ACTIVE).orElse(false);
		if (!active) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Your account is not active.");
		}
		if (request == null || request.deviceId() == null) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "deviceId is required.");
		}

		// 2. booking exists and is the caller's, also for admins
		BookingDto booking = bookings.findById(bookingId)
			.filter(b -> b.ownerId() == userId)
			.map(OwnedBooking::booking)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Booking not found."));

		// 3. device exists, is the caller's and not revoked
		ActiveDevice device = devices.findActive(request.deviceId(), userId)
			.orElseThrow(() -> new ApiException(ErrorCode.DEVICE_REVOKED,
					"This device is not registered or was revoked. Register the device again."));

		// 4. booking BOOKED
		if (booking.status() != BookingStatus.BOOKED) {
			throw new ApiException(ErrorCode.BOOKING_NOT_ACTIVE, "The booking is " + booking.status() + ".");
		}

		// 5. start - 10 min <= now <= end - 10 min
		Instant start = booking.start().toInstant();
		Instant end = booking.end().toInstant();
		if (now.isBefore(start.minus(WINDOW_MARGIN)) || now.isAfter(end.minus(WINDOW_MARGIN))) {
			throw new ApiException(ErrorCode.OUTSIDE_CHECKIN_WINDOW,
					"Check-in is possible from 10 minutes before the start until 10 minutes before the end.");
		}

		// 6. ACTIVE terminal at the resource
		long resourceId = booking.resource().id();
		ActiveTerminal terminal = terminals.findActiveByResource(resourceId)
			.orElseThrow(() -> new ApiException(ErrorCode.NO_TERMINAL, "This resource has no active terminal."));

		SignedTicket ticket = ticketSigner.sign(booking.id(), resourceId, terminal.id(), device.publicKey(), end, now);
		SignedTerminalUpdate update = updateSigner.sign(terminal.id(), acks.ackFor(terminal.id()), now);
		log.info("Ticket issued: booking {}, device {}, jti {}", booking.id(), device.id(), ticket.jti());
		audit.record(new AuditEntry(userId, "TICKET_ISSUED", "BOOKING", booking.id(), AuditOutcome.SUCCESS,
				Map.of("bookingId", booking.id(), "deviceId", device.id(), "jti", ticket.jti().toString(), "exp",
						ticket.expiresAt().getEpochSecond())));

		return new TicketResponse(ticket.jws(), ticket.expiresAt(),
				new TicketResponse.Terminal(terminal.id(), terminal.resourceId(), terminal.publicKey()), update.jws());
	}

}
