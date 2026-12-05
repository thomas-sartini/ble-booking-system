package ch.hslu.blebooking.mobile.api.storage

import ch.hslu.blebooking.mobile.model.NativeStorageResult

interface NativeStorageDelegate {
    fun save(key: String, value: String): NativeStorageResult
    fun get(key: String): NativeStorageResult
    fun remove(key: String): NativeStorageResult
}
