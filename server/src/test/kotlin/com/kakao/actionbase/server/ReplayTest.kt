package com.kakao.actionbase.server

import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Index
import com.kakao.actionbase.codec.IndexField
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Property
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.Queue
import com.kakao.actionbase.engine.data.NewMessage
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.engine.storage.counter
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import org.junit.jupiter.api.Assertions.assertEquals
import reactor.core.publisher.Mono
import tools.jackson.databind.JsonNode
import kotlin.random.Random

class ReplayTest {
    data class Step(
        val collection: String,
        val operations: List<Operation> = emptyList(),
        val send: List<String> = emptyList(),
        val commit: Long? = null,
    )

    data class Replay(
        val logs: List<String>,
        val shuffled: Boolean = false,
    )

    private class MemoryLog : Log {
        val lines = mutableListOf<String>()

        override fun append(records: List<Record>): Mono<Void> = Mono.fromRunnable { lines += records.map(json::writeValueAsString) }
    }

    private val storage = MemoryStorage()
    private val wal = MemoryLog()
    private val cdc = MemoryLog()
    private val origin = Origin("alice", "r-1")

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "replay.yaml")
    fun `replaying a log gives the same rows`(
        given: List<Step>,
        `when`: Replay,
        then: Int,
    ) {
        shop(storage, wal, cdc).use { engine -> given.forEach { engine.run(it) } }

        `when`.logs.map { if (it == "wal") wal else cdc }.forEach { log ->
            val records = log.lines.map(json::readTree)
            assertEquals(then, records.size)
            assertEquals(rows(storage), replayed(records))
            if (`when`.shuffled) assertShuffled(records)
        }
    }

    private fun assertShuffled(records: List<JsonNode>) =
        repeat(
            20,
        ) { seed -> assertEquals(rows(storage).withoutZeros(), replayed((records + records).shuffled(Random(seed))).withoutZeros()) }

    private fun replayed(records: List<JsonNode>) =
        MemoryStorage().also { empty -> shop(empty).use { engine -> records.forEach { engine.replay(it) } } }.let(::rows)

    private fun Engine.replay(record: JsonNode) =
        mutations
            .write(
                record["database"].asString(),
                record["collection"].asString(),
                listOf(json.treeToValue(record["operation"], Operation::class.java)),
                origin,
                Mode.SYNC,
            ).block()

    private fun Engine.run(step: Step) {
        if (step.operations.isNotEmpty()) mutations.write("shop", step.collection, step.operations, origin).block()
        if (step.send.isNotEmpty()) {
            val messages = step.send.mapIndexed { seq, value -> NewMessage("alice", seq.toLong(), json.valueToTree(value)) }
            queues.send("shop", step.collection, messages, origin).block()
        }
        step.commit?.let { until ->
            (0 until PARTITIONS).forEach { queues.commit("shop", step.collection, it, until, origin).block() }
        }
    }

    private fun rows(storage: MemoryStorage): List<Pair<List<Byte>, List<Byte>>> =
        storage
            .table(STORAGE)
            .scan(byteArrayOf(), ByteArray(8) { -1 }, Int.MAX_VALUE)
            .block()!!
            .map { it.key.toList() to it.value.toList() }

    private fun List<Pair<List<Byte>, List<Byte>>>.withoutZeros() = filterNot { it.second == counter(0).toList() }

    private fun shop(
        storage: MemoryStorage,
        wal: Log = MemoryLog(),
        cdc: Log = MemoryLog(),
    ): Engine =
        Engine(storage, wal, cdc).also { engine ->
            listOf(Database("shop"), likes, purchases, users, views, Queue("shop", "events", PARTITIONS, STORAGE))
                .forEach { engine.definitions.create(it, "alice").block() }
        }

    private companion object {
        const val PARTITIONS = 3
        const val STORAGE = "actionbase.data"
        val name = Field(Type.STRING)
        val price = listOf(Property("price", Type.LONG), Property("memo", Type.STRING), Property("meta", Type.OBJECT))
        val byPrice = listOf(Index("price", listOf(IndexField("price"))))
        val likes = Collection("shop", "likes", Schema.Edge(name, name, price, indexes = byPrice), STORAGE)
        val purchases = Collection("shop", "purchases", Schema.MultiEdge(Field(Type.LONG), name, name, price, indexes = byPrice), STORAGE)
        val users = Collection("shop", "users", Schema.Vertex(name, price), STORAGE)
        val views = Collection("shop", "views", Schema.ImmutableEdge(name, name, price, indexes = byPrice), STORAGE)
    }
}
