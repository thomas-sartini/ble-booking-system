package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

/** What the app remembers about a terminal: the key pinned for a booking and its latest signed update. */
internal class TerminalKeyStore(private val storage: SecureStorage) {
    data class TerminalPin(val terminalId: Long, val resourceId: Long, val publicKey: String)

    fun savePin(userId: Long, bookingId: Long, terminalId: Long, resourceId: Long, publicKey: String) {
        try { storage.save("ble_terminal_pin_${userId}_$bookingId", "$terminalId|$resourceId|$publicKey") }
        catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
                "Could not retain terminal identity for check-out", e)
        }
    }

    fun pin(userId: Long, bookingId: Long): TerminalPin? {
        val raw = try { storage.get("ble_terminal_pin_${userId}_$bookingId") }
            catch (e: Exception) {
                throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
                    "Could not read terminal identity for check-out", e)
            } ?: return null
        val fields = raw.split('|')
        if (fields.size != 3) return null
        val tid = fields[0].toLongOrNull() ?: return null
        val rid = fields[1].toLongOrNull() ?: return null
        return TerminalPin(tid, rid, fields[2])
    }

    fun saveUpdate(terminalId: Long, update: String) {
        try { storage.save("ble_terminal_update_$terminalId", update) }
        catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
                "Could not persist terminal update", e)
        }
    }

    fun update(terminalId: Long): String? = try {
        storage.get("ble_terminal_update_$terminalId")
    } catch (e: Exception) {
        throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
            "Could not read terminal update", e)
    }
}
