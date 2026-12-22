package com.kakao.actionbase.codec

import net.jpountz.xxhash.XXHashFactory

class Row(
    val key: ByteArray,
    val value: ByteArray,
)

sealed interface Write {
    val key: ByteArray

    class Put(
        override val key: ByteArray,
        val value: ByteArray,
    ) : Write

    class Delete(
        override val key: ByteArray,
    ) : Write

    class Increment(
        override val key: ByteArray,
        val delta: Long,
    ) : Write
}

class Layout(
    name: String,
    val schema: Schema,
) {
    private val table = hash(name)
    private val names = schema.names.associateBy(::hash)

    fun load(operation: Operation): List<Write> {
        val event = schema.event(operation)
        return if (schema is Schema.ImmutableEdge) append(event) else change(event.key, State(), next(State(), event))
    }

    fun next(
        state: State,
        event: Event,
    ): State = state.next(event, schema.names)

    fun append(event: Event): List<Write> {
        val puts = puts(event.key, next(State(), event.copy(op = Op.INSERT)))
        return if (event.op == Op.DELETE) puts.map { Write.Delete(it.key) } else puts
    }

    fun change(
        key: Key,
        before: State,
        after: State,
    ): List<Write> {
        if (before == after) return emptyList()
        val state = Write.Put(stateKey(key), encode(after))
        val puts = puts(key, after)
        val deletes =
            puts(key, before)
                .filter { old -> puts.none { it.key.contentEquals(old.key) } }
                .map { Write.Delete(it.key) }
        return listOf(state) + puts + deletes + increments(key, before, after)
    }

    fun stateKey(key: Key): ByteArray = head(key.source, STATE).put(key.target).toByteArray()

    fun lockKey(key: Key): ByteArray = head(key.source, LOCK).put(key.target).toByteArray()

    fun countKey(
        node: Any,
        direction: Direction,
    ): ByteArray = head(node, COUNT).put(direction.code).toByteArray()

    fun decodeState(value: ByteArray): State {
        val reader = RowReader(value)
        val active = reader.read<Byte>() == ACTIVE
        val version = reader.read<Long>()
        val stored = reader.entries { next().let { Versioned(read(), it) } }
        return State(active, version, stored[CREATED_AT]?.version, stored[DELETED_AT]?.version, stored.named())
    }

    fun edge(
        key: Key,
        state: State,
    ): Edge = edge(key, state.version, state.properties.mapValues { it.value.value })

    fun vertex(
        key: Key,
        state: State,
    ): Vertex = Vertex(state.version, key.source, schema.properties.associate { it.name to state[it.name] })

    fun decodeEdge(row: Row): Edge {
        val parts = RowReader(row.key, HASH_SIZE).remaining()
        val key = keyOf(parts.first()!!, parts.last()!!, parts[DIRECTION_AT])
        val value = RowReader(row.value)
        return edge(key, value.read(), value.entries { next() }.named())
    }

    internal fun indexHead(
        index: Index,
        node: Any,
        direction: Direction,
    ): ByteArray = head(node, INDEX).put(direction.code).put(hash(index.name)).toByteArray()

    private fun edge(
        key: Key,
        version: Long,
        values: Map<String, Any?>,
    ): Edge {
        val properties = schema.properties.associate { it.name to values[it.name] }
        return when (schema) {
            is Schema.MultiEdge -> Edge(version, key.source, values[SOURCE], values[TARGET], properties)
            else -> Edge(version, null, key.source, key.target, properties)
        }
    }

    private fun keyOf(
        near: Any,
        far: Any,
        direction: Any?,
    ): Key =
        when {
            schema is Schema.MultiEdge -> Key(far, far)
            direction == Direction.OUT.code -> Key(near, far)
            else -> Key(far, near)
        }

    private fun encode(state: State): ByteArray =
        RowWriter()
            .put(if (state.active) ACTIVE else INACTIVE)
            .put(state.version)
            .apply { state.properties.forEach { (name, it) -> put(hash(name)).put(it.value).put(it.version) } }
            .apply { state.createdAt?.let { put(CREATED_AT).put(it).put(it) } }
            .apply { state.deletedAt?.let { put(DELETED_AT).put(it).put(it) } }
            .toByteArray()

    private fun puts(
        key: Key,
        state: State,
    ): List<Write.Put> {
        val value = value(state)
        return nodes(key, state).flatMap { node ->
            schema.indexes.map { Write.Put(indexKey(it, node, key, state), value) }
        }
    }

    private fun increments(
        key: Key,
        before: State,
        after: State,
    ): List<Write.Increment> =
        (nodes(key, after).map { it to 1L } + nodes(key, before).map { it to -1L })
            .groupBy({ (node, _) -> node.near to node.direction }, { (_, delta) -> delta })
            .mapValues { it.value.sum() }
            .filterValues { it != 0L }
            .map { (node, delta) -> Write.Increment(countKey(node.first, node.second), delta) }

    private fun value(state: State): ByteArray =
        RowWriter()
            .put(state.version)
            .apply { state.properties.forEach { (name, it) -> put(hash(name)).put(it.value) } }
            .toByteArray()

    private fun indexKey(
        index: Index,
        node: Node,
        key: Key,
        state: State,
    ): ByteArray =
        RowWriter()
            .raw(indexHead(index, node.near, node.direction))
            .apply { index.fields.forEach { put(field(it.name, key, state), it.order) } }
            .put(node.far)
            .toByteArray()

    private fun field(
        name: String,
        key: Key,
        state: State,
    ): Any? =
        when (name) {
            "version" -> state.version
            "source" -> key.source
            "target" -> key.target
            else -> state[name]
        }

    private data class Node(
        val direction: Direction,
        val near: Any,
        val far: Any,
    )

    private fun nodes(
        key: Key,
        state: State,
    ): List<Node> =
        when {
            !state.active || schema is Schema.Vertex -> {
                emptyList()
            }

            schema is Schema.MultiEdge -> {
                listOf(Node(Direction.OUT, state[SOURCE]!!, key.source), Node(Direction.IN, state[TARGET]!!, key.source))
            }

            else -> {
                listOf(Node(Direction.OUT, key.source, key.target), Node(Direction.IN, key.target, key.source))
            }
        }.filter { it.direction in schema.direction.each }

    private fun head(
        node: Any,
        type: Byte,
    ): RowWriter {
        val head =
            RowWriter()
                .put(node)
                .put(table)
                .put(type)
                .toByteArray()
        return RowWriter().raw(XXHASH.hash(head, 0, head.size, 0).bigEndian()).raw(head)
    }

    private fun <T> RowReader.entries(value: RowReader.() -> T): Map<Int, T> =
        generateSequence { if (hasNext()) read<Int>() to value() else null }.toMap()

    private fun <T> Map<Int, T>.named(): Map<String, T> = mapNotNull { (code, value) -> names[code]?.let { it to value } }.toMap()
}

private const val LOCK: Byte = -1
private const val COUNT: Byte = -2
private const val STATE: Byte = -3
private const val INDEX: Byte = -4

private const val ACTIVE: Byte = 1
private const val INACTIVE: Byte = 0

private const val HASH_SIZE = 4
private const val DIRECTION_AT = 3

private val XXHASH = XXHashFactory.safeInstance().hash32()
private val CREATED_AT = hash("__InsertTs__")
private val DELETED_AT = hash("__DeleteTs__")

fun timestamp(time: Long): ByteArray = RowWriter().put(time).toByteArray()

fun timeOf(timestamp: ByteArray): Long = RowReader(timestamp).read()

fun hash(text: String): Int = text.toByteArray().let { XXHASH.hash(it, 0, it.size, 0) }

private fun Int.bigEndian(): ByteArray = ByteArray(HASH_SIZE) { (this ushr 8 * (HASH_SIZE - 1 - it)).toByte() }
