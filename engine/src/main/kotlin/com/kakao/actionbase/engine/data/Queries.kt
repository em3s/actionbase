package com.kakao.actionbase.engine.data

import com.kakao.actionbase.codec.Condition
import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Key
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
import com.kakao.actionbase.engine.storage.Storage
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
    private val storage: Storage,
) {
    fun edges(
        database: String,
        name: String,
        sources: List<Any>,
        targets: List<Any>,
        filter: String? = null,
    ): Mono<Edges> =
        collection(database, name)
            .flatMap { collection ->
                require(collection.schema is Schema.Edge) { "Only edges can be read by source and target" }
                val keys = sources.flatMap { source -> targets.map { collection.schema.key(source = source, target = it) } }
                edges(collection, keys, filter)
            }

    fun edges(
        database: String,
        name: String,
        ids: List<Any>,
        filter: String? = null,
    ): Mono<Edges> =
        collection(database, name)
            .flatMap { collection ->
                require(collection.schema is Schema.MultiEdge) { "Only multi edges can be read by id" }
                edges(collection, ids.map { collection.schema.key(id = it) }, filter)
            }

    fun vertices(
        database: String,
        name: String,
        ids: List<Any>,
        filter: String? = null,
    ): Mono<Vertices> =
        collection(database, name)
            .flatMap { collection ->
                require(collection.schema is Schema.Vertex) { "'$name' does not store vertices" }
                val conditions = collection.schema.filters(filter)
                activeStates(collection, ids.map { collection.schema.key(id = it) })
                    .map { states -> states.map { (key, state) -> collection.layout.vertex(key, state) } }
                    .map { vertices -> Vertices(vertices.filter { it.properties.matches(conditions) }) }
            }

    fun counts(
        database: String,
        name: String,
        nodes: List<Any>,
        direction: Direction,
    ): Mono<List<Count>> =
        collection(database, name)
            .flatMap { collection ->
                require(collection.schema !is Schema.ImmutableEdge) { "Immutable edges are not counted" }
                collection.checkDirection(direction)
                val keys =
                    nodes
                        .map { collection.schema.node(it, direction) }
                        .distinct()
                        .associateWith { collection.layout.countKey(it, direction) }
                storage
                    .table(collection.storage)
                    .get(keys.values.toList())
                    .map { rows -> rows.associate { it.key.toList() to countOf(it.value) } }
                    .map { counts -> keys.map { (node, key) -> Count(node, counts[key.toList()] ?: 0) } }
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
        collection(database, name)
            .flatMap { collection ->
                require(limit in 1..MAX_LIMIT) { "limit must be in 1..$MAX_LIMIT, got $limit" }
                collection.checkDirection(direction)
                val schema = collection.schema
                val layout = collection.layout
                val found = schema.indexes.find { it.name == index } ?: throw NotFound("Index '$index' does not exist")
                val start = schema.node(node, direction)
                val keys = layout.range(found, start, direction, schema.ranges(range), cursor?.let(::decodeCursor))
                val conditions = schema.filters(filter)
                storage
                    .table(collection.storage)
                    .scan(keys.start, keys.stop, limit + 1)
                    .map { rows ->
                        val page = rows.take(limit)
                        val nextCursor = if (rows.size > limit) encodeCursor(layout.cursor(found, start, direction, page.last())) else null
                        Edges(page.map(layout::decodeEdge).filter { it.matches(conditions) }, nextCursor)
                    }
            }

    private fun collection(
        database: String,
        name: String,
    ): Mono<Collection> = Mono.fromCallable { catalog.collection(database, name) }

    private fun edges(
        collection: Collection,
        keys: List<Key>,
        filter: String?,
    ): Mono<Edges> {
        val conditions = collection.schema.filters(filter)
        return activeStates(collection, keys)
            .map { states -> states.map { (key, state) -> collection.layout.edge(key, state) } }
            .map { edges -> Edges(edges.filter { it.matches(conditions) }) }
    }

    private fun activeStates(
        collection: Collection,
        keys: List<Key>,
    ): Mono<Map<Key, State>> {
        val rowKeys = keys.distinct().associateWith { collection.layout.stateKey(it) }
        require(rowKeys.size in 1..MAX_KEYS) { "Read 1 to $MAX_KEYS keys at a time, got ${rowKeys.size}" }
        return storage
            .table(collection.storage)
            .get(rowKeys.values.toList())
            .map { rows -> rows.associate { it.key.toList() to collection.layout.decodeState(it.value) } }
            .map { states -> rowKeys.mapValues { (_, rowKey) -> states[rowKey.toList()] ?: State() }.filterValues { it.active } }
    }

    private fun Collection.checkDirection(direction: Direction) =
        require(direction in schema.direction.each) { "'$collection' does not store the ${direction.name.lowercase()} direction" }

    private companion object {
        const val DEFAULT_LIMIT = 25
        const val MAX_LIMIT = 1000
        const val MAX_KEYS = 1000
    }
}

private fun Edge.matches(conditions: List<Condition>): Boolean =
    (properties + mapOf("version" to version, "source" to source, "target" to target)).matches(conditions)

private fun Map<String, Any?>.matches(conditions: List<Condition>): Boolean = conditions.all { it.matches(this[it.field]) }

private fun encodeCursor(cursor: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(cursor)

private fun decodeCursor(cursor: String): ByteArray =
    runCatching { Base64.getUrlDecoder().decode(cursor) }
        .getOrElse { throw IllegalArgumentException("Malformed cursor '$cursor'", it) }
