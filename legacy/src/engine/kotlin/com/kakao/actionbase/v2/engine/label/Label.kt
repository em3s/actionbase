package com.kakao.actionbase.v2.engine.label

import com.kakao.actionbase.codec.Key
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.State
import com.kakao.actionbase.codec.Vertex
import com.kakao.actionbase.codec.Versioned
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.codec.key
import com.kakao.actionbase.codec.node
import com.kakao.actionbase.codec.timestamp
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.log.Status
import com.kakao.actionbase.v2.core.code.EncodedKey
import com.kakao.actionbase.v2.core.code.Index
import com.kakao.actionbase.v2.core.code.KeyFieldValue
import com.kakao.actionbase.v2.core.code.KeyValue
import com.kakao.actionbase.v2.core.edge.Edge
import com.kakao.actionbase.v2.core.edge.TraceEdge
import com.kakao.actionbase.v2.core.metadata.Direction
import com.kakao.actionbase.v2.core.metadata.EdgeOperation
import com.kakao.actionbase.v2.core.types.DataType
import com.kakao.actionbase.v2.core.types.Field
import com.kakao.actionbase.v2.core.types.StructType
import com.kakao.actionbase.v2.engine.Graph
import com.kakao.actionbase.v2.engine.cdc.CdcContext
import com.kakao.actionbase.v2.engine.entity.EntityName
import com.kakao.actionbase.v2.engine.entity.LabelEntity
import com.kakao.actionbase.v2.engine.sql.DataFrame
import com.kakao.actionbase.v2.engine.sql.Row
import com.kakao.actionbase.v2.engine.sql.ScanFilter
import com.kakao.actionbase.v2.engine.sql.StatKey
import com.kakao.actionbase.v2.engine.sql.WherePredicate
import legacy.Ticket
import legacy.fieldToV4
import legacy.toV3
import legacy.toV3Value
import legacy.toV4
import legacy.v4Value
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import com.kakao.actionbase.codec.Edge as V4Edge

private const val ID = "_id"

/** A v2 label is a view on one v4 collection. Every read and write goes through the v4 engine. */
open class Label(
    val graph: Graph,
    private val collection: Collection,
) {
    val entity: LabelEntity = collection.toV3()
    val name: EntityName get() = entity.name
    private val database get() = collection.database
    private val table get() = collection.collection
    private val schema get() = entity.schema

    fun mutate(
        edges: List<TraceEdge>,
        op: EdgeOperation,
        alias: EntityName? = null,
        bulk: Boolean = false,
        failOnExist: Boolean = false,
    ): Mono<List<CdcContext>> = Flux.fromIterable(edges).concatMap { write(it, op, alias ?: name, Ticket("", it.traceId, quiet = true)) }.collectList()

    fun mutate(
        edge: TraceEdge,
        op: EdgeOperation,
        alias: EntityName? = null,
        bulk: Boolean = false,
        failOnExist: Boolean = false,
    ): Mono<CdcContext> = mutate(listOf(edge), op, alias, bulk, failOnExist).map { it.single() }

    internal fun write(
        edge: TraceEdge,
        op: EdgeOperation,
        alias: EntityName,
        ticket: Ticket,
        actor: String = "default",
    ): Mono<CdcContext> =
        graph.engine.mutations
            .write(alias.service, alias.nameNotNull, listOf(edge.toOperation(op)), Origin(actor, ticket.text), com.kakao.actionbase.engine.Mode.SYNC)
            .map { results ->
                check(results.single().status != Status.ERROR) { results.single().error!! }
                graph.records.take(ticket).singleOrNull() ?: CdcContext(name, edge, op, EdgeOperationStatus.valueOf(results.single().status.name), null, null, 0)
            }

    internal fun Edge.toOperation(op: EdgeOperation): Operation {
        if (op == EdgeOperation.PURGE) throw UnsupportedOperationException("v4 has no PURGE")
        val properties = (props - ID).mapValues { it.value.v4Value() }
        return if (collection.schema is Schema.Vertex) {
            Operation(Op.valueOf(op.name), vertex = Vertex(ts, src, properties))
        } else {
            Operation(Op.valueOf(op.name), V4Edge(ts, props[ID], src, tgt, properties))
        }
    }

    fun scan(
        scanFilter: ScanFilter,
        stats: Set<StatKey>,
    ): Mono<DataFrame> {
        if (StatKey.OFFSET in stats) return Mono.error(UnsupportedOperationException("v4 has one cursor for a page, not one for a row"))
        val index = requireNotNull(entity.indices.find { it.name == scanFilter.indexName }) { "Index not found: ${scanFilter.indexName}" }
        val conditions = scanFilter.otherPredicates.associateBy { it.key }
        val prefix = index.fields.takeWhile { it.name in conditions }.map { conditions.getValue(it.name) }
        val open = prefix.indexOfFirst { it !is WherePredicate.Eq }.let { if (it < 0) prefix.size else it }
        val ranged = prefix.take(if (prefix.getOrNull(open) is WherePredicate.In) open else open + 1)
        val filtered = scanFilter.otherPredicates - ranged.toSet()
        return Flux
            .fromIterable(scanFilter.srcSet)
            .concatMap { src ->
                graph.engine.queries.scan(database, table, index.name, src, scanFilter.dir.toV4(), ranged.text(), filtered.text(), scanFilter.offset, scanFilter.limit)
            }.collectList()
            .map { pages ->
                val rows = pages.flatMap { page -> page.edges.map { it.toRow(scanFilter.dir, stats) } }
                DataFrame(rows, structType(stats), offsets = pages.map { it.nextCursor }, hasNext = pages.map { it.nextCursor != null })
            }
    }

    fun getSelf(
        src: List<Any>,
        stats: Set<StatKey>,
    ): Mono<DataFrame> = Flux.fromIterable(src).concatMap { read(listOf(it to it), Direction.OUT, stats) }.reduce(DataFrame::plus)

    fun get(
        src: Any,
        tgt: Any,
        dir: Direction,
        stats: Set<StatKey>,
    ): Mono<DataFrame> = get(src, listOf(tgt), dir, stats)

    fun get(
        src: Any,
        tgt: List<Any>,
        dir: Direction,
        stats: Set<StatKey>,
    ): Mono<DataFrame> = read(tgt.map { if (dir == Direction.OUT) src to it else it to src }, dir, stats)

    fun get(
        src: List<Any>,
        tgt: List<Any>,
        stats: Set<StatKey>,
    ): Mono<DataFrame> = read(src.flatMap { s -> tgt.map { s to it } }, Direction.OUT, stats)

    fun count(
        srcSet: Set<Any>,
        dir: Direction,
    ): Mono<DataFrame> =
        graph.engine.queries.counts(database, table, srcSet.toList(), dir.toV4()).map { counts ->
            val type = if (dir == Direction.OUT) schema.src.dataType else schema.tgt.dataType
            val fields = arrayOf(Field("src", type, false), Field("COUNT(1)", DataType.LONG, false), Field("dir", DataType.STRING, false))
            DataFrame(counts.map { Row(arrayOf(it.node, it.count, dir)) }, StructType(fields))
        }

    fun count(
        src: Any,
        dir: Direction,
    ): Mono<DataFrame> = count(setOf(src), dir)

    /** WITH_ALL also returned deleted edges. The v4 API never does, so their rows are read and decoded with the v4 layout. */
    private fun read(
        pairs: List<Pair<Any, Any>>,
        dir: Direction,
        stats: Set<StatKey>,
    ): Mono<DataFrame> {
        val edges =
            if (StatKey.WITH_ALL in stats) {
                Flux
                    .fromIterable(pairs)
                    .map { (src, tgt) -> collection.schema.key(source = src, target = tgt) }
                    .concatMap { key -> state(key).map { collection.layout.edge(key, it) to it.active } }
            } else {
                graph.engine.queries
                    .edges(database, table, pairs.map { it.first }.distinct(), pairs.map { it.second }.distinct())
                    .flatMapIterable { it.edges }
                    .map { it to true }
            }
        return edges
            .map { (edge, active) -> edge.toRow(dir, stats, active) }
            .collectList()
            .map { DataFrame(it, structType(stats)) }
    }

    protected fun state(key: Key): Mono<State> =
        rows().get(listOf(collection.layout.stateKey(key))).mapNotNull { rows -> rows.firstOrNull()?.let { collection.layout.decodeState(it.value) } }

    protected fun rows() = graph.storage.table(collection.storage)

    protected fun lockKey(edge: Edge): ByteArray = collection.layout.lockKey(collection.schema.key(source = edge.src, target = edge.tgt))

    protected fun stateKey(
        src: Any,
        tgt: Any,
    ): ByteArray = collection.layout.stateKey(collection.schema.key(source = src, target = tgt))

    protected fun indexRow(
        edge: Edge,
        dir: Direction,
        index: String,
    ): Write.Put {
        val node = collection.schema.node(if (dir == Direction.OUT) edge.src else edge.tgt, dir.toV4())
        val head = collection.layout.indexHead(collection.schema.indexes.single { it.name == index }, node, dir.toV4())
        val properties = collection.schema.properties.associate { it.name to Versioned(edge.ts, edge.props[it.name].v4Value()) }
        return collection.layout
            .change(collection.schema.key(source = edge.src, target = edge.tgt), State(), State(true, edge.ts, edge.ts, null, properties))
            .filterIsInstance<Write.Put>()
            .single { it.key.take(head.size) == head.toList() }
    }

    private fun structType(stats: Set<StatKey>) = if (StatKey.WITH_ALL in stats) schema.allStructType else schema.structType

    private fun V4Edge.toRow(
        dir: Direction,
        stats: Set<StatKey>,
        active: Boolean = true,
    ): Row {
        val (near, far) = if (dir == Direction.OUT) source to target else target to source
        val values = properties + (ID to id) + mapOf("dir" to dir.name, "ts" to version, "src" to near, "tgt" to far, "active" to active)
        return Row(structType(stats).fieldNames.map { values[it].toV3Value() }.toTypedArray())
    }

    override fun toString(): String = "Label(entity=$entity)"
}

private fun Iterable<WherePredicate>.text(): String =
    joinToString(";") {
        val (op, value) =
            when (it) {
                is WherePredicate.In -> "in" to it.values.joinToString(",")
                is WherePredicate.Eq -> "eq" to it.value
                is WherePredicate.Gt -> "gt" to it.value
                is WherePredicate.Gte -> "gte" to it.value
                is WherePredicate.Lt -> "lt" to it.value
                is WherePredicate.Lte -> "lte" to it.value
                is WherePredicate.Between -> "bt" to "${it.from},${it.to}"
            }
        "${fieldToV4(it.key)}:$op:$value"
    }

/** The lock part of the old base class, on the v4 lock row. */
open class AbstractLabel<T>(
    graph: Graph,
    collection: Collection,
) : Label(graph, collection) {
    val coder = Coder()
    val indexNameToIndex = entity.indices.associateBy { it.name }

    fun releaseLock(
        traceId: String,
        lockEdge: KeyValue<T>,
    ): Mono<Boolean> = rows().deleteIfEquals(lockEdge.key as ByteArray, lockEdge.value as ByteArray).also { check(traceId.isNotEmpty()) }

    fun findStaleLockAndClear(
        lockEdge: KeyValue<T>,
        lockTimeout: Long,
    ): Mono<Void> = throw UnsupportedOperationException("v4 clears $lockEdge while it waits for the lock, not after $lockTimeout ms on request")

    fun clearLock(
        traceId: String,
        lockEdge: KeyValue<T>,
    ): Mono<Boolean> = releaseLock(traceId, lockEdge)

    fun create(
        keyField: EncodedKey<T>,
        value: T,
    ): Mono<Void> = rows().write(listOf(Write.Put(keyField.key as ByteArray, value as ByteArray)))

    fun getRawHashEdgeValueForTest(
        src: Any,
        tgt: Any,
    ): Mono<ByteArray> = rows().get(listOf(stateKey(src, tgt))).mapNotNull { it.firstOrNull()?.value }

    @Suppress("UNCHECKED_CAST")
    fun setnxOnLock(
        keyField: EncodedKey<T>,
        value: T,
    ): Mono<Boolean> = rows().putIfAbsent(keyField.key as ByteArray, value as ByteArray)

    @Suppress("UNCHECKED_CAST")
    inner class Coder {
        fun encodeLockEdge(
            edge: Edge,
            id: Int,
        ): KeyValue<T> = KeyValue(lockKey(edge) as T, encodeLockEdgeValue(edge.ts)).also { check(id == entity.id) }

        fun encodeLockEdgeValue(ts: Long): T = timestamp(ts) as T

        fun encodeIndexedEdge(
            ts: Long,
            src: Any,
            tgt: Any,
            props: Map<String, Any?>,
            dir: Direction,
            id: Int,
            index: Index?,
        ): KeyFieldValue<T> {
            check(id == entity.id)
            return indexRow(Edge(ts, src, tgt, props), dir, index!!.name).let { KeyFieldValue(it.key as T, it.value as T) }
        }
    }
}
