package com.kakao.actionbase.engine.data

import com.kakao.actionbase.codec.Condition
import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Key
import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.State
import com.kakao.actionbase.codec.Vertex
import com.kakao.actionbase.codec.cursor
import com.kakao.actionbase.codec.filters
import com.kakao.actionbase.codec.key
import com.kakao.actionbase.codec.node
import com.kakao.actionbase.codec.range
import com.kakao.actionbase.codec.ranges
import com.kakao.actionbase.engine.Catalog
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.NotFound
import com.kakao.actionbase.engine.storage.countOf
import reactor.core.publisher.Mono
import java.util.Base64

data class Count(
    val node: Any,
    val count: Long,
)

data class Edges(
    val edges: List<Edge>,
    val nextCursor: String? = null,
)

data class Vertices(
    val vertices: List<Vertex>,
)

class Queries(
    private val catalog: Catalog,
    private val tables: Tables,
) {
    fun edges(
        database: String,
        name: String,
        sources: List<Any>,
        targets: List<Any>,
        filter: String? = null,
    ): Mono<Edges> =
        with(database, name) {
            require(schema is Schema.Edge) { "Only edges can be read by source and target" }
            states(sources.flatMap { source -> targets.map { schema.key(source = source, target = it) } })
                .map { found -> Edges(found.map { (key, state) -> layout.edge(key, state) }.matching(schema.filters(filter))) }
        }

    fun edges(
        database: String,
        name: String,
        ids: List<Any>,
        filter: String? = null,
    ): Mono<Edges> =
        with(database, name) {
            require(schema is Schema.MultiEdge) { "Only multi edges can be read by id" }
            states(ids.map { schema.key(id = it) })
                .map { found -> Edges(found.map { (key, state) -> layout.edge(key, state) }.matching(schema.filters(filter))) }
        }

    fun vertices(
        database: String,
        name: String,
        ids: List<Any>,
        filter: String? = null,
    ): Mono<Vertices> =
        with(database, name) {
            require(schema is Schema.Vertex) { "'$collection' does not store vertices" }
            schema.filters(filter).let { conditions ->
                states(ids.map { schema.key(id = it) }).map { found ->
                    Vertices(found.map { (key, state) -> layout.vertex(key, state) }.filter { it.properties.match(conditions) })
                }
            }
        }

    fun counts(
        database: String,
        name: String,
        nodes: List<Any>,
        direction: Direction,
    ): Mono<List<Count>> =
        with(database, name) {
            require(schema !is Schema.ImmutableEdge) { "Immutable edges are not counted" }
            checkDirection(direction)
            nodes.map { schema.node(it, direction) }.distinct().let { distinct ->
                tables.of(this).get(distinct.map { layout.countKey(it, direction) }).map { rows ->
                    rows.associate { it.key.toList() to countOf(it.value) }.let { counts ->
                        distinct.map { Count(it, counts[layout.countKey(it, direction).toList()] ?: 0) }
                    }
                }
            }
        }

    fun scan(
        database: String,
        name: String,
        index: String,
        node: Any,
        direction: Direction,
        range: String? = null,
        filter: String? = null,
        cursor: String? = null,
        limit: Int = DEFAULT_LIMIT,
    ): Mono<Edges> =
        with(database, name) {
            require(limit in 1..MAX_LIMIT) { "limit must be in 1..$MAX_LIMIT, got $limit" }
            checkDirection(direction)
            (schema.indexes.find { it.name == index } ?: throw NotFound("Index '$index' does not exist")).let { found ->
                schema.node(node, direction).let { start ->
                    layout.range(found, start, direction, schema.ranges(range), cursor?.let(::decode)).let { keys ->
                        tables.of(this).scan(keys.start, keys.stop, limit + 1).map { rows ->
                            Edges(
                                rows.take(limit).map(layout::decodeEdge).matching(schema.filters(filter)),
                                rows.nextCursor(limit) { layout.cursor(found, start, direction, it) },
                            )
                        }
                    }
                }
            }
        }

    private fun <T : Any> with(
        database: String,
        name: String,
        action: Collection.() -> Mono<T>,
    ): Mono<T> = Mono.defer { catalog.collection(database, name).action() }

    private fun Collection.checkDirection(direction: Direction) =
        require(direction in schema.direction.each) { "'$collection' does not store the ${direction.name.lowercase()} direction" }

    private fun Collection.states(keys: List<Key>): Mono<List<Pair<Key, State>>> =
        keys.distinct().let { distinct ->
            require(distinct.size in 1..MAX_KEYS) { "Read 1 to $MAX_KEYS keys at a time, got ${distinct.size}" }
            tables.of(this).get(distinct.map(layout::stateKey)).map { rows ->
                rows.associate { it.key.toList() to layout.decodeState(it.value) }.let { states ->
                    distinct.mapNotNull { key -> states[layout.stateKey(key).toList()]?.takeIf { it.active }?.let { key to it } }
                }
            }
        }

    private companion object {
        const val DEFAULT_LIMIT = 25
        const val MAX_LIMIT = 1000
        const val MAX_KEYS = 1000
    }
}

private fun List<Edge>.matching(conditions: List<Condition>): List<Edge> =
    filter { edge ->
        (edge.properties + mapOf("version" to edge.version, "source" to edge.source, "target" to edge.target)).match(conditions)
    }

private fun Map<String, Any?>.match(conditions: List<Condition>): Boolean = conditions.all { it.matches(this[it.field]) }

private fun List<Row>.nextCursor(
    limit: Int,
    cursor: (Row) -> ByteArray,
): String? = if (size > limit) Base64.getUrlEncoder().withoutPadding().encodeToString(cursor(this[limit - 1])) else null

private fun decode(cursor: String): ByteArray =
    runCatching { Base64.getUrlDecoder().decode(cursor) }.getOrElse { throw IllegalArgumentException("Malformed cursor '$cursor'", it) }
