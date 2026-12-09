package ch.hslu.blebooking.mobile.ble.connection

import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.communication.ble.model.TerminalBleProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okio.BufferedSink
import okio.BufferedSource
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.io.Closeable
import java.nio.charset.StandardCharsets

/** Only RFC 7464 delimitation. Okio buffers the stream; kotlinx.serialization parses JSON. */
internal class JsonRecordStream(private val source: BufferedSource, private val sink: BufferedSink) {
    fun read(startRecordDeadline: () -> Closeable): String {
        if (source.readByte() != RECORD_SEPARATOR.toByte()) invalid()
        return startRecordDeadline().use {
            val end = source.indexOf(LINE_FEED.toByte(), 0, MAX_BYTES + 1L)
            if (end < 0) invalid()
            val body = source.readByteString(end)
            source.skip(1)
            val json = try {
                StandardCharsets.UTF_8.newDecoder().decode(body.asByteBuffer()).toString()
            } catch (_: Exception) { invalid() }
            validate(json)
            json
        }
    }

    fun write(body: ByteString) {
        sink.writeByte(RECORD_SEPARATOR).write(body).writeByte(LINE_FEED).flush()
    }

    companion object {
        private const val RECORD_SEPARATOR = 0x1e
        private const val LINE_FEED = 0x0a
        private const val MAX_BYTES = TerminalBleProfile.MAX_MESSAGE_BYTES

        /** Bound input before parsing, and reject Java strings that cannot round-trip as UTF-8. */
        fun validate(json: String): ByteString {
            if (json.length > MAX_BYTES || '\r' in json || '\n' in json || json.startsWith('\uFEFF')) invalid()
            if (!StandardCharsets.UTF_8.newEncoder().canEncode(json)) invalid()
            val encoded = json.encodeUtf8()
            if (encoded.size > MAX_BYTES) invalid()
            val value = try { Json.parseToJsonElement(json) } catch (_: Exception) { invalid() }
            if (value !is JsonObject) invalid()
            return encoded
        }

        private fun invalid(): Nothing = throw BleTransportFailure(BleError.INVALID_MESSAGE)
    }
}
