package com.kakao.actionbase.engine.data

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL
import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Event
import com.kakao.actionbase.codec.Json
import com.kakao.actionbase.codec.Key
import com.kakao.actionbase.codec.Layout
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
import com.kakao.actionbase.engine.storage.Storage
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
    private val tenant: String,
    private val catalog: Catalog,
    private val storage: Storage,
    private val queries: Queries,
    private val locks: Locks,
    private val wal: Log,
    private val cdc: Log,
    private val async: Log,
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
            .fromCallable {
                val collection = catalog.collection(database, name)
                val ctx = Context(tenant, collection, storage.table(collection.storage), name, origin, mode ?: collection.mode, lock)
                require(ctx.mode == Mode.SYNC || async.enabled) { "Async mode needs a WAL or an async queue, and this server has none" }
                ctx to operations.map { ctx.toChange(it) }
            }.flatMap { (ctx, changes) ->
                val log = if (ctx.mode == Mode.ASYNC) async else wal
                log
                    .append(changes.map { it.record })
                    .thenMany(Flux.fromIterable(changes.groupBy { ctx.groupKey(it.event.key) }.values))
                    .flatMap { group ->
                        when {
                            ctx.mode == Mode.ASYNC -> Mono.just(group.map { Outcome(it, Status.QUEUED) })
                            ctx.schema is Schema.ImmutableEdge -> append(ctx, group)
                            else -> readModifyWrite(ctx, group)
                        }.onErrorResume { error ->
                            logger.error("Write failed on {}.{}", database, name, error)
                            Mono.just(group.map { Outcome(it, Status.ERROR, error = error.message ?: error.toString()) })
                        }
                    }.collectList()
                    .map { groups ->
                        val outcomes = groups.flatten().associateBy { it.change }
                        changes.map { outcomes.getValue(it).toResult(ctx.schema) }
                    }
            }.runEvenIfCancelled()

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
        Mono
            .fromCallable {
                val schema = catalog.collection(database, name).schema
                require(schema is Schema.ImmutableEdge) { "Only immutable edges can be deleted by range" }
            }.flatMap { queries.scan(database, name, index, node, direction, range, limit = limit) }
            .flatMap { page -> write(database, name, page.edges.map { Operation(Op.DELETE, it) }, origin, Mode.SYNC) }
            .map { results ->
                check(results.none { it.status == Status.ERROR }) { results.firstNotNullOf { it.error } }
                results.size
            }

    private fun append(
        ctx: Context,
        group: List<Change>,
    ): Mono<List<Outcome>> =
        ctx.table
            .write(group.flatMap { ctx.layout.append(it.event) })
            .thenReturn(group.map { Outcome(it, if (it.event.op == Op.DELETE) Status.DELETED else Status.CREATED) })

    private fun readModifyWrite(
        ctx: Context,
        group: List<Change>,
    ): Mono<List<Outcome>> {
        val key = group.first().event.key
        val rmw = {
            ctx.table
                .get(listOf(ctx.layout.stateKey(key)))
                .map { rows -> rows.firstOrNull()?.let { ctx.layout.decodeState(it.value) } ?: State() }
                .flatMap { before ->
                    val states = group.runningFold(before) { state, change -> ctx.layout.next(state, change.event) }
                    val outcomes = group.zip(states.zipWithNext()) { change, (old, new) -> Outcome(change, status(old, new), old, new) }
                    ctx.table
                        .write(ctx.layout.change(key, before, states.last()))
                        .then(cdc.append(outcomes.map { ctx.toCdc(it) }))
                        .thenReturn(outcomes)
                }
        }
        return if (ctx.lock) locks.hold(ctx.table, ctx.layout.lockKey(key), rmw) else rmw()
    }

    private companion object {
        val logger = LoggerFactory.getLogger(Mutations::class.java)
    }
}

private class Change(
    val event: Event,
    val record: Record,
)

private class Outcome(
    val change: Change,
    val status: Status,
    val before: State = State(),
    val after: State = State(),
    val error: String? = null,
) {
    fun toResult(schema: Schema): Result {
        val key = change.event.key
        return when (schema) {
            is Schema.MultiEdge, is Schema.Vertex -> Result(status, id = key.source, error = error)
            is Schema.Edge, is Schema.ImmutableEdge -> Result(status, source = key.source, target = key.target, error = error)
        }
    }
}

private class Context(
    val tenant: String,
    val collection: Collection,
    val table: Table,
    val name: String,
    val origin: Origin,
    val mode: Mode,
    val lock: Boolean,
) {
    val schema = collection.schema
    val layout = collection.layout

    fun groupKey(key: Key): Any = if (schema is Schema.ImmutableEdge) key.source else key

    fun toChange(request: Operation): Change {
        val operation = request.withJson(schema)
        val event = schema.event(operation)
        return Change(
            event,
            Record(
                id = ulid(),
                time = System.currentTimeMillis(),
                tenant = tenant,
                database = collection.database,
                collection = collection.collection,
                alias = name.takeIf { it != collection.collection },
                kind = schema.kind,
                operation = operation,
                mode = mode,
                actor = origin.actor,
                requestId = origin.requestId,
                key = if (schema is Schema.ImmutableEdge) "${event.key.source}" else "${event.key.source}:${event.key.target}",
            ),
        )
    }

    fun toCdc(outcome: Outcome): Record {
        val key = outcome.change.event.key
        return outcome.change.record.copy(
            status = outcome.status,
            before = layout.item(key, outcome.before),
            after = layout.item(key, outcome.after),
        )
    }
}

private fun Layout.item(
    key: Key,
    state: State,
): Any? =
    when {
        !state.active -> null
        schema is Schema.Vertex -> vertex(key, state)
        else -> edge(key, state)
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

private fun State.visible(): State = copy(createdAt = null, deletedAt = null, properties = properties.filterValues { it.value != null })

private fun Operation.withJson(schema: Schema): Operation {
    val objects = schema.properties.filter { it.type == Type.OBJECT }.map { it.name }
    return copy(
        edge = edge?.run { copy(properties = properties.withJson(objects)) },
        vertex = vertex?.run { copy(properties = properties.withJson(objects)) },
    )
}

private fun Map<String, Any?>.withJson(objects: List<String>): Map<String, Any?> =
    mapValues { (name, value) -> if (name in objects && value != null && value !is Json) Json(json.writeValueAsString(value)) else value }

private fun <T : Any> Mono<T>.runEvenIfCancelled(): Mono<T> = Mono.defer { Mono.fromFuture(toFuture().thenApply { it!! }, true) }
