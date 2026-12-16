package ch.hslu.blebooking.mobile.feature.terminal.access

import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.communication.ble.BleSessionManager
import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.session.SessionService
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.Auth
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.Hello
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.Proof
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.TerminalResult
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.Update
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.execute
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.AuthRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.AuthResponse
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.HelloRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.ProofAction
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.ProofRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.UpdateRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.proofOutcome
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessResult
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessStatus
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingAction
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore
import ch.hslu.blebooking.mobile.feature.terminal.pending.ReceiptSyncService
import ch.hslu.blebooking.mobile.feature.terminal.ticket.CheckInAttempt
import ch.hslu.blebooking.mobile.feature.terminal.ticket.TicketManager
import ch.hslu.blebooking.mobile.feature.terminal.ticket.TicketValidator
import kotlin.time.Clock
import kotlinx.serialization.json.JsonObject

/**
 * Entry point of the access feature: the secure exchange with a terminal for check-in, check-out
 * and recovery of an uncertain operation. Callers run it inside a registered-device session.
 * The marker is persisted before PROOF, and an uncertain result is never repeated automatically.
 */
internal class AccessManager(
    private val sessionService: SessionService,
    private val bleManager: BleManager,
    private val pending: PendingManager,
    private val sync: ReceiptSyncService,
    private val tickets: TicketManager,
    private val clock: Clock
) {
    /** Check-in with a prepared ticket; [retryOperationId] repeats a retryable operation. */
    suspend fun checkIn(attempt: CheckInAttempt, retryOperationId: String? = null): BleAccessResult =
        guarded(attempt.identity.userId) { progress ->
            val manager = bleManager
            BleSessionManager.withConnection(manager, attempt.target, attempt.terminalPublicKey) { session ->
                // The ticket may have expired while the native transport established CoC/TLS.
                TicketValidator.requireFresh(attempt, clock.now())
                val challenge = handshake(session, progress, attempt.terminalId, attempt.resourceId,
                    tickets.latestUpdate(attempt.terminalId, attempt.terminalUpdate),
                    AuthRequest.CheckIn(attempt.ticket, retryOperationId),
                    beforeAuth = { TicketValidator.requireFresh(attempt, clock.now()) })
                progress.phase = Phase.PROOF
                if (retryOperationId == null) {
                    pending.mark(attempt.identity.userId, PendingProofStore.Pending(
                        op = challenge.operationId,
                        bookingId = attempt.bookingId,
                        terminalId = attempt.terminalId,
                        resourceId = attempt.resourceId,
                        terminalPublicKey = attempt.terminalPublicKey,
                        dkid = attempt.identity.dkid
                    ))
                }
                settle(session, attempt.identity, attempt.terminalId, attempt.resourceId,
                    attempt.terminalPublicKey,
                    Proof(ProofRequest(challenge, ProofAction.CHECK_IN, attempt.bookingId,
                        attempt.terminalId, attempt.resourceId, attempt.ticketId),
                        sign = { bytes -> sessionService.signDeviceProof(attempt.identity, bytes) })
                ) { result -> TerminalResult.verifyOwn(result, attempt, challenge.operationId) }
            }
        }

    /** Check-out at the pinned terminal; [retry] repeats the operation saved in [saved]. */
    suspend fun checkOut(identity: DeviceIdentity, terminal: Terminal,
                         saved: PendingProofStore.Pending, retry: Boolean): BleAccessResult {
        if (saved.action != PendingAction.CHECK_OUT || identity.dkid != saved.dkid) {
            throw BleAccessException(BleAccessError.PENDING_OPERATION)
        }
        return guarded(identity.userId) { progress ->
            BleSessionManager.withConnection(bleManager, terminal, saved.terminalPublicKey) { session ->
                val challenge = handshake(session, progress, saved.terminalId, saved.resourceId,
                    pending.cachedUpdate(saved.terminalId),
                    AuthRequest.CheckOut(saved.bookingId, if (retry) saved.op else null))
                val operation = saved.copy(op = challenge.operationId)
                progress.phase = Phase.PROOF
                if (!retry) pending.mark(identity.userId, operation)
                settle(session, identity, operation.terminalId, operation.resourceId,
                    operation.terminalPublicKey,
                    Proof(ProofRequest(challenge, ProofAction.CHECK_OUT, operation.bookingId,
                        operation.terminalId, operation.resourceId),
                        sign = { bytes -> sessionService.signDeviceProof(identity, bytes) })
                ) { result -> TerminalResult.verifyCheckOut(result, operation) }
            }
        }
    }

    /**
     * Asks the terminal how an uncertain operation ended (QUERY). [booking], when given, must be
     * the booking the pending operation belongs to.
     */
    suspend fun recover(identity: DeviceIdentity, booking: Booking?, terminal: Terminal,
                        operation: PendingProofStore.Pending): BleAccessResult {
        if ((booking != null && (booking.id != operation.bookingId.toString() ||
                booking.resourceId != operation.resourceId.toString())) ||
            identity.dkid != operation.dkid) {
            throw BleAccessException(BleAccessError.PENDING_OPERATION)
        }
        return BleSessionManager.withConnection(bleManager, terminal, operation.terminalPublicKey) { session ->
            val challenge = handshake(session, Progress(), operation.terminalId, operation.resourceId,
                pending.cachedUpdate(operation.terminalId), AuthRequest.Query(operation.op))
            settle(session, identity, operation.terminalId, operation.resourceId,
                operation.terminalPublicKey,
                Proof(ProofRequest(challenge, ProofAction.QUERY, operation.bookingId,
                    operation.terminalId, operation.resourceId),
                    sign = { bytes -> sessionService.signDeviceProof(identity, bytes) })
            ) { result -> TerminalResult.verifyRecovered(result, operation) }
        }
    }

    /** HELLO, an optional UPDATE and AUTH_REQ: the part every flow shares. Returns the challenge. */
    private suspend fun handshake(
        session: BleSessionManager, progress: Progress, terminalId: Long, resourceId: Long,
        update: String?, auth: AuthRequest, beforeAuth: () -> Unit = {}
    ): AuthResponse {
        progress.phase = Phase.HELLO
        session.execute(Hello(HelloRequest(terminalId, resourceId)))
        progress.phase = Phase.UPDATE
        if (update != null) session.execute(Update(UpdateRequest(update)))
        beforeAuth()
        progress.phase = Phase.AUTH_REQ
        val challenge = session.execute(Auth(auth))
        progress.operationId = challenge.operationId
        return challenge
    }

    /**
     * Sends [proof] and turns the terminal's reply into a result: a receipt that [verify] accepts
     * is stored and completes the operation; storage-full is synchronised for a retry; anything
     * else leaves the outcome unknown. After a completion the receipts are synchronised.
     */
    private suspend fun settle(
        session: BleSessionManager, identity: DeviceIdentity, terminalId: Long, resourceId: Long,
        terminalPublicKey: String, proof: Proof, verify: (JsonObject) -> JsonObject?
    ): BleAccessResult {
        val operationId = proof.request.challenge.operationId
        val outcome = session.proofOutcome(proof,
            acceptResult = { result ->
                val receipt = verify(result)
                if (receipt != null) pending.complete(identity.userId, operationId, receipt)
                BleAccessResult(operationId,
                    if (receipt != null) BleAccessStatus.COMPLETED else BleAccessStatus.OUTCOME_UNKNOWN)
            },
            onStorageFull = {
                pending.markRetryable(identity.userId, operationId)
                sync.syncAfterResult(session, terminalId, resourceId, terminalPublicKey)
            })
        if (outcome.status == BleAccessStatus.COMPLETED) {
            sync.postResult(session, identity.userId, terminalId, resourceId, terminalPublicKey, operationId)
        }
        return outcome
    }

    /** Adds the phase to failures and updates the pending marker after a proof rejection. */
    private suspend fun guarded(userId: Long, block: suspend (Progress) -> BleAccessResult): BleAccessResult {
        val progress = Progress()
        try {
            return block(progress)
        } catch (error: BleConnectionException) {
            progress.operationId?.let { operationId ->
                when (error.reason) {
                    BleError.DOOR_OPEN -> pending.markRetryable(userId, operationId)
                    BleError.TERMINAL_REJECTED_PROOF -> pending.clearRejected(userId, operationId)
                    else -> Unit
                }
            }
            throw BleConnectionException(error.reason, "phase=${progress.phase}; ${error.message}")
        }
    }

    private enum class Phase { SECURE_CONNECTION_SETUP, HELLO, UPDATE, AUTH_REQ, PROOF }

    private class Progress {
        var phase = Phase.SECURE_CONNECTION_SETUP
        var operationId: String? = null
    }
}
