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

    override fun open(options: Map<String, String>): Storage =
        URI(requireNotNull(options["url"]) { "Storage 'slatedb' needs options.url, such as s3://bucket/actionbase" })
            .also { loadLibrary() }
            .let { url -> open(url.path.trim('/'), ObjectStore.resolve("${url.resolve("/")}")) }

    private fun open(
        path: String,
        store: ObjectStore,
    ): Storage = DbBuilder(path, store).apply { withMergeOperator(Sum) }.use { SlateStorage(store, it.build().join()) }

    private fun loadLibrary() {
        System.setProperty(
            "uniffi.component.slatedb.libraryOverride",
            Native.extractFromResourcePath("slatedb_uniffi", Db::class.java.classLoader).absolutePath,
        )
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
            .flatMap { Mono.fromFuture { batch(it).use(db::write) } }
            .flatMap { written -> Mono.fromFuture { written.awaitDurable() }.doFinally { written.close() } }

    override fun putIfAbsent(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = locks.putIfAbsent(key, value)

    override fun deleteIfEquals(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = locks.deleteIfEquals(key, value).filter { it }.switchIfEmpty(deleteStored(key, value))

    private fun deleteStored(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> =
        get(listOf(key))
            .filter { rows -> rows.any { it.value.contentEquals(value) } }
            .flatMap { write(listOf(Write.Delete(key))).thenReturn(true) }
            .defaultIfEmpty(false)

    private fun batch(writes: List<Write>): WriteBatch = WriteBatch().apply { writes.forEach { add(it) } }

    private fun WriteBatch.add(write: Write) =
        when (write) {
            is Write.Put -> put(prefix + write.key, write.value)
            is Write.Delete -> delete(prefix + write.key)
            is Write.Increment -> merge(prefix + write.key, counter(write.delta))
        }
}

private object Sum : MergeOperator {
    override fun merge(
        key: ByteArray,
        existing: ByteArray?,
        operand: ByteArray,
    ): ByteArray = counter((existing?.let(::countOf) ?: 0) + countOf(operand))
}
