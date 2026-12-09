package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

/** Receipts of other users' operations collected from a terminal, waiting to reach the backend. */
internal class CourierOutbox(private val storage: SecureStorage) {
    private val index = StorageIndex(storage, "ble_courier_outbox", "Could not read receipt outbox")

    fun save(terminalId: Long, eventNumber: Long, receipt: String) {
        try {
            storage.save("ble_courier_${terminalId}_$eventNumber", receipt)
            index.add("$terminalId:$eventNumber")
        } catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR, "Could not persist courier receipt", e)
        }
    }

    fun remove(terminalId: Long, eventNumber: Long) {
        try {
            storage.remove("ble_courier_${terminalId}_$eventNumber")
            index.remove("$terminalId:$eventNumber")
        } catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR, "Could not remove uploaded courier receipt", e)
        }
    }

    fun entries(): List<Pair<Long, Long>> = index.list().mapNotNull { entry ->
        val parts = entry.split(':')
        if (parts.size == 2) parts[0].toLongOrNull()?.let { tid -> parts[1].toLongOrNull()?.let { tid to it } } else null
    }

    fun read(terminalId: Long, eventNumber: Long): String? = try {
        storage.get("ble_courier_${terminalId}_$eventNumber")
    } catch (e: Exception) {
        throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR, "Could not read courier receipt", e)
    }
}
