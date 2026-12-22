package com.kakao.actionbase.engine.storage

import com.kakao.actionbase.codec.ByteOrder
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.core.storage.HBaseRecord
import com.kakao.actionbase.core.storage.MutationRequest
import com.kakao.actionbase.engine.datastore.impl.end
import reactor.core.publisher.Mono

/** The v3 storage operations on a v4 table. */
open class StorageTable(
    private val table: Table,
) {
    fun get(key: ByteArray): Mono<ByteArray> = table.get(listOf(key)).mapNotNull { it.firstOrNull()?.value }

    fun get(keys: List<ByteArray>): Mono<List<HBaseRecord>> = table.get(keys).map { rows -> rows.map { HBaseRecord(key = it.key, value = it.value) } }

    fun put(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Void> = table.write(listOf(Write.Put(key, value)))

    fun delete(key: ByteArray): Mono<Void> = table.write(listOf(Write.Delete(key)))

    fun scan(
        prefix: ByteArray,
        limit: Int,
        start: ByteArray?,
        stop: ByteArray?,
    ): Mono<List<HBaseRecord>> =
        table
            .scan(maxOf(prefix, start ?: prefix, ByteOrder), prefix.end().let { end -> minOf(end, stop ?: end, ByteOrder) }, limit)
            .map { rows -> rows.map { HBaseRecord(key = it.key, value = it.value) } }

    fun increment(
        key: ByteArray,
        delta: Long,
    ): Mono<Long> = table.write(listOf(Write.Increment(key, delta))).then(table.get(listOf(key))).map { countOf(it.single().value) }

    fun batch(requests: List<MutationRequest>): Mono<Void> =
        table.write(
            requests.map {
                when (it) {
                    is MutationRequest.Put -> Write.Put(it.key, it.value)
                    is MutationRequest.Delete -> Write.Delete(it.key)
                    is MutationRequest.Increment -> Write.Increment(it.key, it.value)
                }
            },
        )

    fun exists(key: ByteArray): Mono<Boolean> = table.get(listOf(key)).map { it.isNotEmpty() }

    fun setIfNotExists(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = table.putIfAbsent(key, value)

    fun deleteIfEquals(
        key: ByteArray,
        expectedValue: ByteArray,
    ): Mono<Boolean> = table.deleteIfEquals(key, expectedValue)
}
