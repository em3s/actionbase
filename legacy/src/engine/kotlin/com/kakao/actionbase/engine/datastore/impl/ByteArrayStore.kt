package com.kakao.actionbase.engine.datastore.impl

import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.core.storage.HBaseRecord
import com.kakao.actionbase.engine.storage.MemoryTable
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.engine.storage.countOf

/** The v3 in-memory store on a v4 table. */
class ByteArrayStore(
    internal val table: Table = MemoryTable(),
) {
    operator fun get(key: ByteArray): ByteArray? = table.get(listOf(key)).block()!!.firstOrNull()?.value

    operator fun set(
        key: ByteArray,
        value: ByteArray,
    ): ByteArray? = write(key, Write.Put(key, value))

    fun remove(key: ByteArray): ByteArray? = write(key, Write.Delete(key))

    fun prefixScan(prefix: ByteArray): List<HBaseRecord> = table.scan(prefix, prefix.end(), Int.MAX_VALUE).block()!!.map { HBaseRecord(key = it.key, value = it.value) }

    fun increment(
        key: ByteArray,
        delta: Long,
    ): Long = write(key, Write.Increment(key, delta)).let { countOf(get(key)!!) }

    fun checkAndSet(
        key: ByteArray,
        expectedValue: ByteArray?,
        newValue: ByteArray?,
    ): Boolean =
        when {
            expectedValue == null && newValue != null -> table.putIfAbsent(key, newValue).block()!!
            expectedValue != null && newValue == null -> table.deleteIfEquals(key, expectedValue).block()!!
            else -> throw UnsupportedOperationException("v4 has no compare and swap between two values")
        }

    private fun write(
        key: ByteArray,
        write: Write,
    ): ByteArray? = get(key).also { table.write(listOf(write)).block() }
}

internal fun ByteArray.end(): ByteArray = if (isEmpty()) ByteArray(64) { -1 } else copyOf(indexOfLast { it != (-1).toByte() } + 1).also { it[it.lastIndex]++ }
