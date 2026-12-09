package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.communication.ble.BleSessionManager
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.communication.networking.dto.request.ReceiptUploadRequestDto
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.Sync
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.TerminalResult
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.Update
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.execute
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.BleTerminalUpdateStatus
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.UpdateRequest
import ch.hslu.blebooking.mobile.feature.terminal.crypto.SignedPayloadDecoder
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Delivers persisted receipts independently of the local access outcome. */
internal class ReceiptSyncService(
    private val apiClient: ApiClient,
    private val store: PendingProofStore,
    private val keys: TerminalKeyStore,
    private val courier: CourierOutbox
) {
    suspend fun retryPending(userId: Long) {
        try {
            retryOutbox(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // An upload failure must not prevent local recovery.
        }
    }

    /** After a local success: uploads the own receipt and synchronises, never failing the result. */
    suspend fun postResult(session: BleSessionManager, userId: Long, tid: Long,
                           rid: Long, pin: String, op: String) {
        try {
            uploadOwnReceipt(session, userId, tid, op)
            syncAfterResult(session, tid, rid, pin)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* A verified and persisted local action remains completed. */ }
    }

    /** Upload failure leaves the verified receipt in durable storage; local success remains valid. */
    private suspend fun uploadOwnReceipt(session: BleSessionManager?, userId: Long,
                                         terminalId: Long, op: String) {
        val raw = store.readReceipt(userId, op) ?: return
        val receipt = try { Json.parseToJsonElement(raw) as? JsonObject } catch (_: Exception) { null } ?: return
        val en = (receipt["en"] as? JsonPrimitive)?.longOrNull ?: return
        val response = apiClient.uploadReceipts(ReceiptUploadRequestDto(listOf(receipt)))
        if (response !is ApiResult.Success) return
        val item = response.data.results.singleOrNull() ?: return
        if (item.tid != terminalId || item.en != en ||
            item.status !in setOf("ACCEPTED", "DUPLICATE")) return
        store.removeReceipt(userId, op)
        val update = updateFor(terminalId, response.data.terminalUpdates) ?: return
        keys.saveUpdate(terminalId, update)
        if (session == null) return
        try { session.execute(Update(UpdateRequest(update))) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep the signed update for the next session. */ }
    }

    private suspend fun retryOutbox(userId: Long) {
        for (op in store.ownOutbox(userId).take(OUTBOX_LIMIT)) {
            val raw = store.readReceipt(userId, op) ?: continue
            val receipt = try { Json.parseToJsonElement(raw) as? JsonObject }
                catch (_: Exception) { null } ?: continue
            val tid = (receipt["tid"] as? JsonPrimitive)?.longOrNull ?: continue
            uploadOwnReceipt(null, userId, tid, op)
        }
        for ((tid, en) in courier.entries().take(OUTBOX_LIMIT)) {
            val raw = courier.read(tid, en) ?: continue
            val receipt = try { Json.parseToJsonElement(raw) as? JsonObject }
                catch (_: Exception) { null } ?: continue
            val response = apiClient.uploadReceipts(ReceiptUploadRequestDto(listOf(receipt)))
            if (response !is ApiResult.Success) return
            val item = response.data.results.singleOrNull() ?: continue
            if (item.tid != tid || item.en != en ||
                item.status !in setOf("ACCEPTED", "DUPLICATE")) continue
            courier.remove(tid, en)
            updateFor(tid, response.data.terminalUpdates)?.let { keys.saveUpdate(tid, it) }
        }
    }

    /** Sync is best effort after local completion; every receipt is verified before forwarding. */
    suspend fun syncAfterResult(session: BleSessionManager, tid: Long, rid: Long, pin: String) {
        try {
            repeat(MAX_SYNC_BATCHES) {
                val batch = session.execute(Sync()).receipts
                if (batch.isEmpty()) return
                if (batch.any { !TerminalResult.verifyCourier(it, tid, rid, pin) }) return
                val numbers = batch.map { (it["en"] as? JsonPrimitive)?.longOrNull ?: return }
                if (numbers.zipWithNext().any { (a, b) -> b != a + 1 }) return
                batch.forEachIndexed { index, receipt ->
                    courier.save(tid, numbers[index], receipt.toString())
                }
                val response = apiClient.uploadReceipts(ReceiptUploadRequestDto(batch))
                if (response !is ApiResult.Success || response.data.results.size != batch.size) return
                if (response.data.results.indices.any { index ->
                    val item = response.data.results[index]
                    item.tid != tid || item.en != numbers[index] ||
                        item.status !in setOf("ACCEPTED", "DUPLICATE")
                }) return
                val update = updateFor(tid, response.data.terminalUpdates, minAck = numbers.first()) ?: return
                keys.saveUpdate(tid, update)
                batch.indices.forEach { courier.remove(tid, numbers[it]) }
                if (session.execute(Update(UpdateRequest(update))).status != BleTerminalUpdateStatus.APPLIED) return
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Local RESULT remains complete; resume sync on a later session. */ }
    }

    /** The first update the backend returned for [terminalId], optionally acknowledging up to [minAck]. */
    private fun updateFor(terminalId: Long, candidates: List<String>, minAck: Long? = null): String? =
        candidates.firstOrNull { candidate ->
            runCatching {
                val claims = SignedPayloadDecoder.claims(candidate, "bk-update+jwt", 512)
                (claims["tid"] as? JsonPrimitive)?.longOrNull == terminalId &&
                    (minAck == null || ((claims["ack"] as? JsonPrimitive)?.longOrNull ?: -1) >= minAck)
            }.getOrDefault(false)
        }

    private companion object {
        const val OUTBOX_LIMIT = 10
        const val MAX_SYNC_BATCHES = 70
    }
}
