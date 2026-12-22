package com.kakao.actionbase.storage.slatedb

import com.kakao.actionbase.codec.ByteOrder
import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.MemoryTable
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.StorageProvider
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.engine.storage.countOf
import com.kakao.actionbase.engine.storage.counter
import com.sun.jna.Native
import io.slatedb.uniffi.Db
import io.slatedb.uniffi.DbBuilder
import io.slatedb.uniffi.KeyRange
import io.slatedb.uniffi.MergeOperator
import io.slatedb.uniffi.ObjectStore
import io.slatedb.uniffi.WriteBatch
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

class SlateStorageProvider : StorageProvider {
    override val type = "slatedb"

    override fun open(options: Map<String, String>): Storage {
        val url = URI(requireNotNull(options["url"]) { "Storage 'slatedb' needs options.url, such as s3://bucket/actionbase" })
        val library = Native.extractFromResourcePath("slatedb_uniffi", Db::class.java.classLoader)
        System.setProperty("uniffi.component.slatedb.libraryOverride", library.absolutePath)

        val store = ObjectStore.resolve("${url.resolve("/")}")
        val builder = DbBuilder(url.path.trim('/'), store)
        builder.withMergeOperator(Sum)
        return SlateStorage(store, builder.use { it.build().join() })
    }
}

class SlateStorage(
    private val store: ObjectStore,
    private val db: Db,
) : Storage {
    override val shared = false

    private val tables = ConcurrentHashMap<String, SlateTable>()

    override fun table(name: String): Table = tables.computeIfAbsent(name) { SlateTable(db, "$it\u0000".toByteArray()) }

    override fun close() {
        db.shutdown().join()
        db.close()
        store.close()
    }
}

class SlateTable(
    private val db: Db,
    private val prefix: ByteArray,
) : Table {
    private val locks = MemoryTable()

    override fun get(keys: List<ByteArray>): Mono<List<Row>> =
        Flux
            .fromIterable(keys)
            .flatMapSequential { key -> Mono.fromFuture { db.get(prefix + key) }.map { Row(key, it) } }
            .collectList()

    override fun scan(
        start: ByteArray,
        stop: ByteArray,
        limit: Int,
    ): Mono<List<Row>> =
        if (ByteOrder.compare(start, stop) >= 0) {
            Mono.just(emptyList())
        } else {
            Mono
                .fromFuture { db.scan(KeyRange(prefix + start, true, prefix + stop, false)) }
                .flatMap { rows -> Mono.fromFuture { rows.nextBatch(limit) }.doFinally { rows.close() } }
                .map { rows -> rows.map { Row(it.key().copyOfRange(prefix.size, it.key().size), it.value()) } }
        }

    override fun write(writes: List<Write>): Mono<Void> =
        Mono
            .just(writes)
            .filter { it.isNotEmpty() }
            .map { all ->
                val batch = WriteBatch()
                all.forEach {
                    when (it) {
                        is Write.Put -> batch.put(prefix + it.key, it.value)
                        is Write.Delete -> batch.delete(prefix + it.key)
                        is Write.Increment -> batch.merge(prefix + it.key, counter(it.delta))
                    }
                }
                batch
            }.flatMap { batch -> Mono.fromFuture { batch.use(db::write) } }
            .flatMap { written -> Mono.fromFuture { written.awaitDurable() }.doFinally { written.close() } }

    override fun putIfAbsent(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = locks.putIfAbsent(key, value)

    override fun deleteIfEquals(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> =
        locks
            .deleteIfEquals(key, value)
            .filter { it }
            .switchIfEmpty(
                get(listOf(key))
                    .filter { rows -> rows.any { it.value.contentEquals(value) } }
                    .flatMap { write(listOf(Write.Delete(key))).thenReturn(true) },
            ).defaultIfEmpty(false)
}

private object Sum : MergeOperator {
    override fun merge(
        key: ByteArray,
        existing: ByteArray?,
        operand: ByteArray,
    ): ByteArray {
        val before = if (existing == null) 0 else countOf(existing)
        return counter(before + countOf(operand))
    }
}
