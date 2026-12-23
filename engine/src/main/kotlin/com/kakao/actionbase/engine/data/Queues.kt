package com.kakao.actionbase.engine.data

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL
import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.hash
import com.kakao.actionbase.engine.Catalog
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.Queue
import com.kakao.actionbase.engine.SEQ
import com.kakao.actionbase.engine.VALUE
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Status
import com.kakao.actionbase.engine.ulid
import reactor.core.publisher.Mono
import tools.jackson.databind.JsonNode

data class NewMessage(
    val key: String,
    val seq: Long,
    val value: JsonNode,
)

data class Message(
    val id: String,
    val seq: Long,
    val value: JsonNode,
)

@JsonInclude(NON_NULL)
data class Sent(
    val status: Status,
    val partition: Int,
    val id: String,
    val error: String? = null,
)

data class Messages(
    val messages: List<Message>,
    val next: Long?,
)

class Queues(
    private val catalog: Catalog,
    private val mutations: Mutations,
    private val queries: Queries,
) {
    fun send(
        database: String,
        name: String,
        messages: List<NewMessage>,
        origin: Origin,
    ): Mono<List<Sent>> =
        Mono
            .fromCallable { catalog.queue(database, name) }
            .map { queue -> messages.map { Operation(Op.INSERT, it.edge(queue)) } }
            .flatMap { mutations.write(database, name, it, origin, Mode.SYNC) }
            .map { results -> results.map { Sent(it.status, (it.source as Long).toInt(), it.target as String, it.error) } }

    fun poll(
        database: String,
        name: String,
        partition: Int,
        after: Long?,
        until: Long?,
        limit: Int,
    ): Mono<Messages> =
        Mono
            .fromCallable { checkPartition(database, name, partition) }
            .flatMap { queries.scan(database, name, SEQ, partition, Direction.OUT, range(after, until), limit = limit) }
            .map { page -> page.edges.map(::message) }
            .map { messages -> Messages(messages, messages.lastOrNull()?.seq ?: after) }

    fun commit(
        database: String,
        name: String,
        partition: Int,
        until: Long,
        origin: Origin,
    ): Mono<Int> {
        val commitBatch = mutations.deleteRange(database, name, SEQ, "$partition", Direction.OUT, "$SEQ:lte:$until", COMMIT_BATCH, origin)
        return Mono
            .fromCallable { checkPartition(database, name, partition) }
            .flatMap { commitBatch }
            .expand { deleted -> if (deleted < COMMIT_BATCH) Mono.empty() else commitBatch }
            .reduce(Int::plus)
    }

    private fun checkPartition(
        database: String,
        name: String,
        partition: Int,
    ) {
        val partitions = catalog.queue(database, name).partitions
        require(partition in 0 until partitions) { "partition must be in 0..${partitions - 1}, got $partition" }
    }

    private fun NewMessage.edge(queue: Queue): Edge =
        Edge(
            version = seq,
            source = Math.floorMod(hash(key), queue.partitions),
            target = ulid(),
            properties = mapOf(SEQ to seq, VALUE to json.writeValueAsString(value)),
        )

    private fun message(edge: Edge): Message =
        Message(edge.target as String, edge.properties[SEQ] as Long, json.readTree(edge.properties[VALUE] as String))

    private fun range(
        after: Long?,
        until: Long?,
    ): String? =
        when {
            after != null && (until == null || after == Long.MAX_VALUE) -> "$SEQ:gt:$after"
            after != null -> "$SEQ:bt:${after + 1},$until"
            until != null -> "$SEQ:lte:$until"
            else -> null
        }

    private companion object {
        const val COMMIT_BATCH = 500
    }
}
