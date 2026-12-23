package com.kakao.actionbase.hbase

import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Index
import com.kakao.actionbase.codec.IndexField
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.log.Status
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import com.kakao.actionbase.test.StorageContract
import org.apache.hadoop.hbase.TableName
import org.apache.hadoop.hbase.io.compress.Compression
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import reactor.core.publisher.Mono

val options =
    mapOf(
        "hbase.zookeeper.quorum" to (System.getenv("HBASE_ZOOKEEPER_QUORUM") ?: "127.0.0.1"),
        "compression" to "GZ",
    )

class HBaseStorageTest : StorageContract(HBaseStorageProvider().open(options)) {
    @Test
    fun `an existing table is used as it is`() {
        val name = "contract.kept${System.nanoTime()}"

        HBaseStorage(options).use { it.create(name).block() }
        HBaseStorage(options + ("compression" to "LZ4")).use { it.create(name).block() }

        assertEquals(Compression.Algorithm.GZ, compressionOf(name))
    }

    @Test
    fun `a write fails when any part of its batch fails`() {
        val name = "contract.batch${System.nanoTime()}"
        val key = "likes".toByteArray()

        HBaseStorage(options).use { storage ->
            storage.create(name).block()
            storage.table(name).write(listOf(Write.Put(key, "text".toByteArray()))).block()

            assertThrows<Exception> {
                storage.table(name).write(listOf(Write.Put("phone".toByteArray(), key), Write.Increment(key, 1))).block()
            }
        }
    }

    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
        - name: a lost index row stays lost, because the state is already saved
          given: { target: phone, lost: INDEX }
          then: { resent: IDLE, scanned: 0, count: 1 }
        - name: a lost count stays lost, because the state is already saved
          given: { target: laptop, lost: COUNT }
          then: { resent: IDLE, scanned: 1, count: 0 }
        - name: a lost state is saved, but the count goes up twice
          given: { target: tablet, lost: STATE }
          then: { resent: CREATED, scanned: 1, count: 2 }
        """,
    )
    fun `sending a write again does not repair one that failed halfway`(
        given: Failure,
        then: Outcome,
    ) {
        val like = Operation(Op.INSERT, Edge(100, source = "alice", target = given.target))

        val first = Engine(LosingStorage(given), tenant = "contract").use { it.write(like) }
        val outcome =
            Engine(HBaseStorage(options), tenant = "contract").use {
                Outcome(
                    resent = it.write(like),
                    scanned =
                        it.queries
                            .scan("shop", "likes", "recent", given.target, Direction.IN)
                            .block()!!
                            .edges.size,
                    count =
                        it.queries
                            .counts("shop", "likes", listOf(given.target), Direction.IN)
                            .block()!!
                            .single()
                            .count,
                )
            }

        assertEquals(Status.ERROR, first)
        assertEquals(then, outcome)
    }

    data class Failure(
        val target: String,
        val lost: Part,
    )

    enum class Part { STATE, INDEX, COUNT }

    data class Outcome(
        val resent: Status,
        val scanned: Int,
        val count: Long,
    )

    private fun Engine.write(operation: Operation): Status =
        mutations
            .write("shop", "likes", listOf(operation), Origin("alice", "1"))
            .block()!!
            .single()
            .status

    private class LosingStorage(
        private val failure: Failure,
        private val storage: Storage = HBaseStorage(options + ("hbase.client.operation.timeout" to "2000")),
    ) : Storage by storage {
        override fun table(name: String): Table =
            storage.table(name).let { table ->
                object : Table by table {
                    override fun write(writes: List<Write>): Mono<Void> = offline(name, writes.lost()) { table.write(writes) }
                }
            }

        private fun List<Write>.lost(): ByteArray =
            when (failure.lost) {
                Part.STATE -> first().key
                Part.INDEX -> filterIsInstance<Write.Put>().last().key
                Part.COUNT -> last().key
            }
    }

    private fun compressionOf(name: String): Compression.Algorithm =
        connect(options).use {
            it.admin
                .getDescriptor(TableName.valueOf(name.replace('.', ':')))
                .join()
                .columnFamilies
                .single()
                .compressionType
        }

    companion object {
        @JvmStatic
        @BeforeAll
        fun define() {
            Engine(HBaseStorage(options), tenant = "contract").use {
                val indexes = listOf(Index("recent", listOf(IndexField("version"))))
                val schema = Schema.Edge(Field(Type.STRING), Field(Type.STRING), indexes = indexes)
                it.definitions.create(Database("shop"), "alice").block()
                it.definitions.create(Collection("shop", "likes", schema, it.defaultStorage), "alice").block()
            }
        }

        private fun offline(
            table: String,
            row: ByteArray,
            action: () -> Mono<Void>,
        ): Mono<Void> =
            Mono.usingWhen(
                Mono.fromCallable { connect(options) },
                { connection ->
                    Mono
                        .fromFuture { connection.getRegionLocator(TableName.valueOf(table.replace('.', ':'))).getRegionLocation(row) }
                        .flatMap { location ->
                            val region = location.region.regionName
                            Mono.usingWhen(
                                Mono.fromFuture { connection.admin.unassign(region) }.thenReturn(region),
                                { action() },
                                { Mono.fromFuture { connection.admin.assign(it) } },
                            )
                        }
                },
                { Mono.fromCallable { it.close() } },
            )

        @JvmStatic
        @AfterAll
        fun drop() =
            connect(options).use { connection ->
                connection.admin
                    .listTableNamesByNamespace("contract")
                    .join()
                    .forEach { name ->
                        connection.admin
                            .disableTable(name)
                            .thenCompose { connection.admin.deleteTable(name) }
                            .join()
                    }
            }
    }
}
