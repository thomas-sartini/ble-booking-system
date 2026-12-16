package ch.hslu.blebooking.mobile.feature.terminal

import ch.hslu.blebooking.mobile.api.ble.BleConnection
import ch.hslu.blebooking.mobile.api.ble.BleConnectionListener
import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.api.ble.BleWriteCallback
import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.crypto.KeyPairPresence
import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.communication.networking.BackendApiClient
import ch.hslu.blebooking.mobile.communication.networking.HttpClientFactory
import ch.hslu.blebooking.mobile.feature.session.auth.AuthManager
import ch.hslu.blebooking.mobile.feature.device.DeviceManager
import ch.hslu.blebooking.mobile.feature.device.identity.DeviceIdentityStorage
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyManager
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyException
import ch.hslu.blebooking.mobile.feature.session.SessionService
import ch.hslu.blebooking.mobile.feature.terminal.access.AccessManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.CourierOutbox
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore
import ch.hslu.blebooking.mobile.feature.terminal.pending.ReceiptSyncService
import ch.hslu.blebooking.mobile.feature.terminal.pending.TerminalKeyStore
import ch.hslu.blebooking.mobile.feature.terminal.ticket.CheckInAttempt
import ch.hslu.blebooking.mobile.feature.terminal.ticket.TicketManager
import ch.hslu.blebooking.mobile.feature.session.token.TokenManager
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json

internal class MemorySecureStorage : SecureStorage {
    val entries = mutableMapOf<String, String>()
    override fun get(key: String): String? = entries[key]
    override fun save(key: String, value: String) { entries[key] = value }
    override fun remove(key: String) { entries.remove(key) }
}

/** Signs with a fixed 64-byte value: the tests exercise the protocol, not native cryptography. */
internal class FakeKeyProvider : DeviceKeyProvider {
    private val keys = mutableMapOf<String, ByteArray>()
    override fun generateKeyPair(alias: String) { keys[alias] = publicKey(1) }
    override fun hasKeyPair(alias: String) =
        if (keys.containsKey(alias)) KeyPairPresence.PRESENT else KeyPairPresence.ABSENT
    override fun getPublicKey(alias: String): ByteArray =
        keys[alias]?.copyOf() ?: throw DeviceKeyException(DeviceKeyErrorReason.KEY_NOT_FOUND)
    override fun sign(alias: String, data: ByteArray): ByteArray {
        if (hasKeyPair(alias) == KeyPairPresence.ABSENT) throw DeviceKeyException(DeviceKeyErrorReason.KEY_NOT_FOUND)
        return ByteArray(64).apply { this[31] = 1; this[63] = 1 }
    }
    override fun deleteKeyPair(alias: String) { keys.remove(alias) }

    companion object {
        fun publicKey(number: Int) = ByteArray(65).apply { this[0] = 4; this[1] = number.toByte(); this[33] = 1 }
    }
}

/**
 * A terminal that answers the protocol over [BleManager]. It signs receipts with a real P-256 key,
 * so the app's own verification runs for real. [proofReply] decides what happens at PROOF.
 */
internal class FakeTerminal(
    val terminalId: Long = 7,
    val resourceId: Long = 3,
    private val onProof: () -> Unit = {}
) : BleManager {
    enum class ProofReply { RECEIPT, BAD_SIGNATURE, STORAGE_FULL, DOOR_OPEN, REJECT, SILENT }

    var proofReply = ProofReply.RECEIPT
    var bookingId = 42L
    var dkid = ""
    /** What a QUERY reports; set to the action of the operation being recovered. */
    var queryAction = "CHECK_IN"
    var ticketId = "-"
    val received = mutableListOf<JsonObject>()
    val types get() = received.map { it["t"]!!.jsonPrimitive.content }
    var connections = 0

    private val keyPair = CryptographyProvider.Default.get(ECDSA).keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    val publicKey: String = base64.encode(keyPair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW))

    private var operationId = ""
    private var action = ""

    override fun connect(terminal: Terminal, terminalPublicKey: String, listener: BleConnectionListener): BleConnection {
        connections++
        listener.onReady()
        return object : BleConnection {
            override fun sendMessage(json: String, callback: BleWriteCallback) {
                val message = Json.parseToJsonElement(json).jsonObject
                received += message
                callback.onComplete(null)
                reply(message)?.let { listener.onMessageReceived(it.toString()) }
            }
            override fun close() {}
        }
    }

    private fun reply(message: JsonObject): JsonObject? = when (message["t"]!!.jsonPrimitive.content) {
        "HELLO" -> buildJsonObject { put("t", "HELLO_ACK"); put("v", 4); put("tid", terminalId); put("rid", resourceId) }
        "UPDATE" -> buildJsonObject { put("t", "UPDATE_RESULT"); put("status", "APPLIED") }
        "AUTH_REQ" -> {
            operationId = message["op"]!!.jsonPrimitive.content
            action = message["act"]!!.jsonPrimitive.content
            buildJsonObject { put("t", "CHALLENGE"); put("c", base64.encode(ByteArray(32) { 5 })) }
        }
        "PROOF" -> { onProof(); proof() }
        "SYNC" -> buildJsonObject { put("t", "SYNC_RESULT"); put("receipts", kotlinx.serialization.json.JsonArray(emptyList())) }
        else -> null
    }

    private fun proof(): JsonObject? = when (proofReply) {
        ProofReply.SILENT -> null
        ProofReply.STORAGE_FULL -> buildJsonObject { put("t", "ERROR"); put("code", "STORAGE_FULL") }
        ProofReply.DOOR_OPEN -> buildJsonObject { put("t", "ERROR"); put("code", "DOOR_OPEN") }
        ProofReply.REJECT -> buildJsonObject { put("t", "ERROR"); put("code", "BAD_PROOF") }
        else -> buildJsonObject {
            put("t", "RESULT")
            put("receipt", receipt(if (action == "QUERY") queryAction else action))
        }
    }

    private fun receipt(act: String): JsonObject {
        val jti = if (act == "CHECK_IN") ticketId else "-"
        val fields = listOf("BLEBK1", "RCPT", terminalId.toString(), resourceId.toString(), "1", operationId,
            act, bookingId.toString(), dkid, jti, "1000", "T")
        var signature = keyPair.privateKey.signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW)
            .generateSignatureBlocking(fields.joinToString("|").encodeToByteArray())
        if (proofReply == ProofReply.BAD_SIGNATURE) signature = signature.copyOf().also { it[0] = (it[0] + 1).toByte() }
        return buildJsonObject {
            put("v", 1); put("tid", terminalId); put("rid", resourceId); put("en", 1); put("op", operationId)
            put("act", act); put("bid", bookingId); put("dkid", dkid); put("jti", jti); put("ts", 1000); put("tq", "T")
            put("sig", base64.encode(signature))
        }
    }
}

/** The three managers of the terminal feature wired to a fake terminal and in-memory storage. */
internal class TerminalFixture(onProof: (TerminalFixture) -> Unit = {}) {
    val now = Instant.fromEpochSeconds(Clock.System.now().epochSeconds)
    val storage = MemorySecureStorage()
    val terminal = FakeTerminal(onProof = { onProof(this) })
    val store = PendingProofStore(storage)
    val keys = TerminalKeyStore(storage)
    private val tokens = TokenManager(storage).also { it.storeTokens("access", "refresh") }
    // Every backend call fails: receipt upload is best effort and must never change a local result.
    private val client = HttpClientFactory.create(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) },
        "https://mock.test/", tokens)
    val api = BackendApiClient(client)
    private val keyManager = DeviceKeyManager(FakeKeyProvider(), DeviceIdentityStorage(storage))
    private val devices = DeviceManager(api, keyManager, "Phone")
    private val session = SessionService(tokens, AuthManager(tokens, api),
        ch.hslu.blebooking.mobile.feature.user.UserService(api), devices)

    val identity = DeviceIdentity(1, 12, "device-key-id", "alias")
    val pending = PendingManager(store, keys)
    val sync = ReceiptSyncService(api, store, keys, CourierOutbox(storage))
    val tickets = TicketManager(api, object : Clock { override fun now() = now }, keys)
    val access = AccessManager(session, terminal, pending, sync, tickets, object : Clock { override fun now() = now })
    val target = Terminal("native-reference")

    suspend fun prepareDeviceKey() {
        val key = keyManager.generateKeyPair(identity.userId)
        keyManager.saveIdentity(identity.userId, identity.deviceId, key.dkid)
    }

    /** A validated ticket for booking 42 at the fake terminal. */
    fun attempt(ticketId: String = "9b1e6c2a-1234-4567-89ab-123456789abc", validForSeconds: Long = 1800) = CheckInAttempt(
        42, identity, target, "ticket-jws", ticketId, Instant.fromEpochSeconds(now.epochSeconds + validForSeconds),
        terminal.terminalId, terminal.resourceId, terminal.publicKey, "update-jws"
    ).also { terminal.dkid = identity.dkid; terminal.ticketId = ticketId }

    fun close() = client.close()
}
