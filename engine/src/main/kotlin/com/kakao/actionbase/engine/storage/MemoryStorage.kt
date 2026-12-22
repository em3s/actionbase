package com.kakao.actionbase.engine.storage

import com.kakao.actionbase.codec.ByteOrder
import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Write
import reactor.core.publisher.Mono
import java.nio.ByteBuffer
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

class MemoryStorageProvider : StorageProvider {
    override val type = "memory"

    override fun open(options: Map<String, String>): Storage = MemoryStorage()
}

class MemoryStorage : Storage {
    override val shared = false

    private val tables = ConcurrentHashMap<String, MemoryTable>()

    override fun table(name: String): MemoryTable = tables.computeIfAbsent(name) { MemoryTable() }
}

class MemoryTable : Table {
    private val rows = TreeMap<ByteArray, ByteArray>(ByteOrder)

    override fun get(keys: List<ByteArray>): Mono<List<Row>> = locked { keys.mapNotNull { key -> rows[key]?.let { Row(key, it) } } }

    override fun scan(
        start: ByteArray,
        stop: ByteArray,
        limit: Int,
    ): Mono<List<Row>> =
        locked {
            if (ByteOrder.compare(start, stop) >= 0) {
                emptyList()
            } else {
                rows
                    .subMap(start, stop)
                    .entries
                    .take(limit)
                    .map { Row(it.key, it.value) }
            }
        }

    override fun write(writes: List<Write>): Mono<Void> = locked { writes.forEach(::apply) }.then()

    override fun putIfAbsent(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = locked { rows.putIfAbsent(key, value) == null }

    override fun deleteIfEquals(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = locked { rows[key].contentEquals(value) && rows.remove(key) != null }

    private fun apply(write: Write) {
        when (write) {
            is Write.Put -> rows[write.key] = write.value
            is Write.Delete -> rows.remove(write.key)
            is Write.Increment -> rows.merge(write.key, counter(write.delta)) { a, b -> counter(countOf(a) + countOf(b)) }
        }
    }

    private fun <T : Any> locked(action: () -> T): Mono<T> = Mono.fromCallable { synchronized(rows, action) }
}

fun counter(value: Long): ByteArray = ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array()

fun countOf(value: ByteArray): Long = ByteBuffer.wrap(value).long
