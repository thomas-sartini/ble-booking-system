package ch.hslu.blebooking.mobile.ble.connection

import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable

class JsonRecordStreamTest {
    @Test fun handlesSplitUtf8AndMultipleRecordsWithoutLosingBoundaries() {
        val input = Buffer().writeUtf8("\u001e{\"name\":\"caffè ☕\"}\n\u001e{}\n")
        val fragmented = object : ForwardingSource(input) {
            override fun read(sink: Buffer, byteCount: Long) = super.read(sink, minOf(1, byteCount))
        }.buffer()
        val records = JsonRecordStream(fragmented, Buffer())
        var deadlines = 0
        val timer = { deadlines++; Closeable { deadlines-- } }
        assertEquals("{\"name\":\"caffè ☕\"}", records.read(timer))
        assertEquals("{}", records.read(timer))
        assertEquals(0, deadlines)
    }

    @Test fun emitsStandardRecordAndAcceptsExactBodyLimit() {
        val output = Buffer()
        val body = "{\"v\":\"" + "a".repeat(2040) + "\"}"
        JsonRecordStream(Buffer(), output).write(JsonRecordStream.validate(body))
        assertEquals("\u001e$body\n", output.readUtf8())
        assertThrows(BleTransportFailure::class.java) { JsonRecordStream.validate(body.replace("a", "è")) }
    }

    @Test fun rejectsMalformedRecordsAndAlwaysCancelsRecordDeadline() {
        val invalid = listOf(
            "{}\n", "\u001e{}\r\n", "\u001e\uFEFF{}\n", "\u001e[]\n",
            "\u001e{bad}\n", "\u001e{\"a\":\n1}\n", "\u001e" + "a".repeat(2049) + "\n",
            "\u001e{}"
        )
        invalid.forEach { wire ->
            var active = false
            assertThrows(BleTransportFailure::class.java) {
                JsonRecordStream(Buffer().writeUtf8(wire), Buffer()).read {
                    active = true
                    Closeable { active = false }
                }
            }
            assertFalse(active)
        }
        val invalidUtf8 = Buffer().writeUtf8("\u001e{\"v\":\"").writeByte(0xff).writeUtf8("\"}\n")
        val failure = assertThrows(BleTransportFailure::class.java) {
            JsonRecordStream(invalidUtf8, Buffer()).read { Closeable {} }
        }
        assertEquals(BleError.INVALID_MESSAGE, failure.error)
    }

    @Test fun rejectsInvalidOutboundJsonAndUnpairedSurrogates() {
        listOf("[]", "null", "{", "{}\n", "\uFEFF{}", "{\"v\":\"\uD800\"}").forEach {
            assertThrows(BleTransportFailure::class.java) { JsonRecordStream.validate(it) }
        }
    }
}
