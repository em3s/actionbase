package com.kakao.actionbase.engine.data

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL
import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Event
import com.kakao.actionbase.codec.Json
import com.kakao.actionbase.codec.Key
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.State
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.codec.event
import com.kakao.actionbase.engine.Catalog
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.kind
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.engine.log.Status
import com.kakao.actionbase.engine.storage.Locks
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.engine.ulid
import org.slf4j.LoggerFactory
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

data class Origin(
    val actor: String,
    val requestId: String,
)

@JsonInclude(NON_NULL)
data class Result(
    val status: Status,
    val id: Any? = null,
    val source: Any? = null,
    val target: Any? = null,
    val error: String? = null,
)

class Mutations(
    private val catalog: Catalog,
    private val tables: Tables,
    private val queries: Queries,
    private val locks: Locks,
    private val wal: Log,
    private val cdc: Log,
) {
    fun write(
        database: String,
        name: String,
        operations: List<Operation>,
        origin: Origin,
        mode: Mode? = null,
        lock: Boolean = true,
    ): Mono<List<Result>> =
        Mono
            .defer {
                catalog.collection(database, name).let { collection ->
                    Request(collection, name, origin, mode ?: collection.mode, lock).run {
                        require(this.mode == Mode.SYNC || wal.enabled) { "Async mode needs a WAL, and this server has none" }
                        changes(operations).let { changes ->
                            wal.append(changes.map { it.record }).then(if (this.mode == Mode.ASYNC) queue(changes) else apply(changes))
                        }
                    }
                }
            }.uninterrupted()

    fun deleteRange(
        database: String,
        name: String,
        index: String,
        node: String,
        direction: Direction,
        range: String?,
        limit: Int,
        origin: Origin,
    ): Mono<Int> =
        Mono.defer {
            require(catalog.collection(database, name).schema is Schema.ImmutableEdge) { "Only immutable edges can be deleted by range" }
            queries
                .scan(database, name, index, node, direction, range = range, limit = limit)
                .map { page -> page.edges.map { Operation(Op.DELETE, it) } }
                .flatMap { deletes -> if (deletes.isEmpty()) Mono.just(0) else deleted(database, name, deletes, origin) }
        }

    private fun deleted(
        database: String,
        name: String,
        deletes: List<Operation>,
        origin: Origin,
    ): Mono<Int> =
        write(database, name, deletes, origin, Mode.SYNC).map { results ->
            results.find { it.status == Status.ERROR }?.let { throw IllegalStateException(it.error) }
            results.size
        }

    private class Request(
        val collection: Collection,
        val name: String,
        val origin: Origin,
        val mode: Mode,
        val lock: Boolean,
    ) {
        val schema = collection.schema

        fun changes(operations: List<Operation>): List<Change> =
            operations.map { it.withJson(schema) }.mapIndexed { order, operation ->
                schema.event(operation).let { Change(order, it, record(operation, it.key)) }
            }

        private fun record(
            operation: Operation,
            key: Key,
        ): Record =
            Record(
                id = ulid(),
                time = System.currentTimeMillis(),
                database = collection.database,
                collection = collection.collection,
                alias = name.takeIf { it != collection.collection },
                kind = schema.kind,
                operation = operation,
                mode = mode,
                actor = origin.actor,
                requestId = origin.requestId,
                key = if (schema is Schema.ImmutableEdge) "${key.source}" else "${key.source}:${key.target}",
            )
    }

    private class Change(
        val order: Int,
        val event: Event,
        val record: Record,
    )

    private fun Request.queue(changes: List<Change>): Mono<List<Result>> = Mono.just(changes.map { result(it, Status.QUEUED) })

    private fun Request.apply(changes: List<Change>): Mono<List<Result>> =
        tables.of(collection).let { table ->
            Flux
                .fromIterable(if (schema is Schema.ImmutableEdge) listOf(changes) else changes.groupBy { it.event.key }.values)
                .flatMap { group -> apply(table, group).onErrorResume { failed(group, it) } }
                .collectList()
                .map { groups -> groups.flatten().sortedBy { it.first }.map { it.second } }
        }

    private fun Request.apply(
        table: Table,
        changes: List<Change>,
    ): Mono<List<Pair<Int, Result>>> =
        when {
            schema is Schema.ImmutableEdge -> append(table, changes)
            lock -> locks.hold(table, collection.layout.lockKey(changes.first().event.key)) { change(table, changes) }
            else -> change(table, changes)
        }

    private fun Request.append(
        table: Table,
        changes: List<Change>,
    ): Mono<List<Pair<Int, Result>>> =
        table
            .write(changes.flatMap { collection.layout.append(it.event) })
            .thenReturn(changes.map { it.order to result(it, if (it.event.op == Op.DELETE) Status.DELETED else Status.CREATED) })

    private fun Request.change(
        table: Table,
        changes: List<Change>,
    ): Mono<List<Pair<Int, Result>>> =
        changes.first().event.key.let { key ->
            table
                .get(listOf(collection.layout.stateKey(key)))
                .map { rows -> rows.firstOrNull()?.let { collection.layout.decodeState(it.value) } ?: State() }
                .map { stored -> changes.runningFold(stored) { state, change -> collection.layout.next(state, change.event) } }
                .flatMap { states ->
                    states.zipWithNext(::status).let { statuses ->
                        table
                            .write(collection.layout.change(key, states.first(), states.last()))
                            .then(cdc.append(changes.indices.map { changed(changes[it], statuses[it], states[it], states[it + 1]) }))
                            .thenReturn(changes.zip(statuses) { change, status -> change.order to result(change, status) })
                    }
                }
        }

    private fun Request.changed(
        change: Change,
        status: Status,
        before: State,
        after: State,
    ): Record =
        change.record.copy(
            status = status,
            before = item(change.event.key, before),
            after = item(change.event.key, after),
        )

    private fun Request.item(
        key: Key,
        state: State,
    ): Any? =
        when {
            !state.active -> null
            schema is Schema.Vertex -> collection.layout.vertex(key, state)
            else -> collection.layout.edge(key, state)
        }

    private fun Request.failed(
        changes: List<Change>,
        error: Throwable,
    ): Mono<List<Pair<Int, Result>>> =
        Mono.fromCallable {
            log.error("Write failed on {}.{}", collection.database, collection.collection, error)
            changes.map { it.order to result(it, Status.ERROR).copy(error = error.message ?: error.toString()) }
        }

    private fun Request.result(
        change: Change,
        status: Status,
    ): Result =
        when (schema) {
            is Schema.MultiEdge, is Schema.Vertex -> Result(status, id = change.event.key.source)
            is Schema.Edge, is Schema.ImmutableEdge -> Result(status, source = change.event.key.source, target = change.event.key.target)
        }

    private companion object {
        val log = LoggerFactory.getLogger(Mutations::class.java)
    }
}

private fun status(
    before: State,
    after: State,
): Status =
    when {
        before.visible() == after.visible() || (!before.active && !after.active) -> Status.IDLE
        !before.active -> Status.CREATED
        !after.active -> Status.DELETED
        else -> Status.UPDATED
    }

private fun State.visible(): State = copy(createdAt = null, deletedAt = null)

private fun Operation.withJson(schema: Schema): Operation =
    schema.properties.filter { it.type == Type.OBJECT }.map { it.name }.toSet().let { objects ->
        copy(
            edge = edge?.run { copy(properties = properties.withJson(objects)) },
            vertex = vertex?.run { copy(properties = properties.withJson(objects)) },
        )
    }

private fun Map<String, Any?>.withJson(objects: Set<String>): Map<String, Any?> =
    mapValues { (name, value) -> if (name in objects && value != null && value !is Json) Json(json.writeValueAsString(value)) else value }

private fun <T : Any> Mono<T>.uninterrupted(): Mono<T> = Mono.defer { Mono.fromFuture(toFuture().thenApply { it!! }, true) }
