package com.kakao.actionbase.engine.service

import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Vertex
import com.kakao.actionbase.core.edge.MutationKey
import com.kakao.actionbase.core.edge.payload.DataFrameEdgeCountPayload
import com.kakao.actionbase.core.edge.payload.DataFrameEdgePayload
import com.kakao.actionbase.core.edge.payload.EdgeBulkMutationRequest
import com.kakao.actionbase.core.edge.payload.EdgeCountPayload
import com.kakao.actionbase.core.edge.payload.EdgePayload
import com.kakao.actionbase.core.edge.payload.MultiEdgeBulkMutationRequest
import com.kakao.actionbase.core.edge.payload.MutationResult
import com.kakao.actionbase.core.edge.UnresolvedEvent
import com.kakao.actionbase.core.metadata.features.FeatureFlags
import com.kakao.actionbase.core.metadata.features.MutationFeature
import com.kakao.actionbase.core.vertex.payload.VertexBulkMutationRequest
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.data.Result
import com.kakao.actionbase.engine.context.RequestContext
import com.kakao.actionbase.engine.metadata.MutationMode
import com.kakao.actionbase.v2.core.metadata.Direction
import com.kakao.actionbase.v2.engine.cdc.CdcContext
import com.kakao.actionbase.v2.engine.sql.ScanFilter
import com.kakao.actionbase.v2.engine.v3.V2BackedEngine
import legacy.Ticket
import legacy.toV3
import legacy.toV4
import legacy.v4Value
import reactor.core.publisher.Mono
import com.kakao.actionbase.codec.Edge as V4Edge
import com.kakao.actionbase.core.metadata.common.Direction as V3Direction

private const val VERTEX_MARKER = "-"

class MutationService(
    private val engine: V2BackedEngine,
    private val featureFlags: FeatureFlags = FeatureFlags(emptyList()),
) {
    /** v3 answered once for each key with the number of its events, v4 answers for each operation. */
    fun mutate(
        database: String,
        alias: String,
        unresolvedEvents: List<UnresolvedEvent>,
        acquireLock: Boolean = true,
        syncMode: MutationMode? = null,
        forceSyncMode: Boolean = false,
        requestContext: RequestContext = RequestContext.DEFAULT,
    ): Mono<List<MutationResult>> {
        if (forceSyncMode) throw UnsupportedOperationException("v4 has no forced mode")
        if (featureFlags.has(FeatureFlags.Scope(database), MutationFeature.INSERT_MERGE)) throw UnsupportedOperationException("v4 has no INSERT_MERGE")
        val ticket = Ticket(requestContext.requestId)
        return engine.graph.engine.mutations
            .write(database, alias, unresolvedEvents.map { it.toOperation() }, Origin(requestContext.actor, ticket.text), syncMode?.let { legacy.mode(it.name) }, acquireLock)
            .map { results ->
                val vertices = engine.getTableBinding(database, alias).schema is Schema.Vertex
                val changes = engine.graph.records.take(ticket)
                val byKey = unresolvedEvents.zip(results).groupBy({ (_, result) -> result.key(vertices) })
                byKey.map { (key, group) -> MutationResult.of(key, group.size, status(group.map { it.second }, changes.of(key))) }
            }
    }

    fun scanDelete(
        database: String,
        alias: String,
        index: String,
        start: Any,
        direction: Direction,
        limit: Int,
        ranges: String?,
    ): Mono<Int> =
        engine.graph.engine.mutations
            .deleteRange(database, alias, index, start.toString(), direction.toV4(), ranges, limit, Origin("-", Ticket("-").text))

    private fun List<CdcContext>.of(key: MutationKey): List<CdcContext> =
        filter {
            when (key) {
                is MutationKey.SourceTarget -> "${it.edge.src}:${it.edge.tgt}" == "${key.source}:${key.target}"
                is MutationKey.Id -> "${it.edge.props["_id"]}" == "${key.id}"
            }
        }

    /** The net status of a key: the state before its first operation against the one after its last. */
    private fun status(
        results: List<Result>,
        changes: List<CdcContext>,
    ): String {
        if (results.size == 1 || changes.size != results.size) return results.last().status.name
        val (before, after) = changes.first().before to changes.last().after
        return when {
            before == after -> "IDLE"
            before == null -> "CREATED"
            after == null -> "DELETED"
            else -> "UPDATED"
        }
    }

    private fun Result.key(vertex: Boolean): MutationKey =
        when {
            vertex -> MutationKey.SourceTarget(id!!, VERTEX_MARKER)
            id != null -> MutationKey.Id(id!!)
            else -> MutationKey.SourceTarget(source!!, target!!)
        }

    private fun UnresolvedEvent.toOperation(): Operation =
        when (this) {
            is EdgeBulkMutationRequest.MutationItem -> edge.run { Operation(Op.valueOf(type.name), V4Edge(version, null, source, target, properties.v4())) }
            is MultiEdgeBulkMutationRequest.MutationItem -> edge.run { Operation(Op.valueOf(type.name), V4Edge(version, id, source, target, properties.v4())) }
            is VertexBulkMutationRequest.MutationItem -> vertex.run { Operation(Op.valueOf(type.name), vertex = Vertex(version, id, properties.v4())) }
            else -> error("Unknown request $this")
        }

    private fun Map<String, Any?>.v4() = mapValues { it.value.v4Value() }
}

class QueryService(
    private val engine: V2BackedEngine,
) {
    private val queries get() = engine.graph.engine.queries

    fun count(
        database: String,
        table: String,
        start: Any,
        direction: Direction,
    ): Mono<EdgeCountPayload> = counts(database, table, listOf(start), direction).map { it.counts.single() }

    fun counts(
        database: String,
        table: String,
        start: List<Any>,
        direction: Direction,
    ): Mono<DataFrameEdgeCountPayload> =
        queries.counts(database, table, start, direction.toV4()).map { counts ->
            DataFrameEdgeCountPayload(counts.map { EdgeCountPayload(it.node, V3Direction.valueOf(direction.name), it.count, emptyMap()) }, counts.size, emptyMap())
        }

    fun gets(
        database: String,
        table: String,
        source: List<Any>,
        target: List<Any>,
        ranges: String? = null,
        filters: String? = null,
    ): Mono<DataFrameEdgePayload> =
        if (engine.getTableBinding(database, table).schema is Schema.MultiEdge && source == target) {
            gets(database, table, source, filters)
        } else {
            queries.edges(database, table, source, target, filters).map { it.edges.toPayload(it.edges.size.toLong()) }
        }

    fun gets(
        database: String,
        table: String,
        ids: List<Any>,
        filters: String? = null,
    ): Mono<DataFrameEdgePayload> = queries.edges(database, table, ids, filters).map { it.edges.toPayload(it.edges.size.toLong()) }

    fun getVertices(
        database: String,
        table: String,
        keys: List<Any>,
        filters: String? = null,
    ): Mono<DataFrameEdgePayload> =
        queries.vertices(database, table, keys, filters).map { found ->
            found.vertices.map { V4Edge(it.version, null, it.id, VERTEX_MARKER, it.properties) }.toPayload(found.vertices.size.toLong())
        }

    fun scan(
        database: String,
        table: String,
        index: String,
        start: Any,
        direction: Direction,
        limit: Int = ScanFilter.defaultLimit,
        offset: String? = null,
        ranges: String? = null,
        filters: String? = null,
        features: List<String> = emptyList(),
    ): Mono<DataFrameEdgePayload> {
        if (features.isNotEmpty()) throw UnsupportedOperationException("v4 has no scan features, got $features")
        return queries.scan(database, table, index, start, direction.toV4(), ranges, filters, offset, limit).map { it.edges.toPayload(-1, it.nextCursor) }
    }

    private fun List<V4Edge>.toPayload(
        total: Long,
        cursor: String? = null,
    ) = DataFrameEdgePayload(
        map { edge -> EdgePayload(edge.version, edge.source!!, edge.target!!, edge.id?.let { mapOf("_id" to it) }.orEmpty() + edge.properties.toV3(), emptyMap()) },
        size,
        total,
        cursor,
        cursor != null,
        emptyMap(),
    )
}
