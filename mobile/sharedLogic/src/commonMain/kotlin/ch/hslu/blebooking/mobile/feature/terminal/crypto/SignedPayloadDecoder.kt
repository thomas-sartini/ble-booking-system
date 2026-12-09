package ch.hslu.blebooking.mobile.feature.terminal.crypto

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.*

/** Structural decoding only: does not verify signatures or validate curve points. */
internal object SignedPayloadDecoder {
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val alphabet = Regex("[A-Za-z0-9_-]+")
    private val kidPattern = Regex("[a-z0-9-]{1,32}")

    fun claims(value: String, type: String, limit: Int): JsonObject {
        require(value.length <= limit)
        val parts = value.split('.')
        require(parts.size == 3)
        val header = Json.parseToJsonElement(decode(parts[0]).decodeToString(throwOnInvalidSequence = true)).jsonObject
        require(header.keys == setOf("alg", "kid", "typ"))
        require(header.string("alg") == "ES256" && header.string("typ") == type)
        require(kidPattern.matches(header.string("kid")))
        require(decode(parts[2]).size == 64)
        return Json.parseToJsonElement(decode(parts[1]).decodeToString(throwOnInvalidSequence = true)).jsonObject
    }

    fun publicKey(value: String): ByteArray {
        require(value.length == 87)
        return decode(value).also { require(it.size == 65 && it[0] == 4.toByte()) }
    }

    private fun decode(value: String): ByteArray {
        require(alphabet.matches(value))
        return base64.decode(value).also { require(base64.encode(it) == value) }
    }

    private fun JsonObject.string(name: String): String = requireNotNull(this[name]).jsonPrimitive.let {
        require(it.isString)
        it.content
    }

}
