package com.kakao.actionbase.codec

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL

enum class Op { INSERT, UPDATE, DELETE }

@JsonInclude(NON_NULL)
data class Edge(
    val version: Long,
    val id: Any? = null,
    val source: Any? = null,
    val target: Any? = null,
    val properties: Map<String, Any?> = emptyMap(),
)

data class Vertex(
    val version: Long,
    val id: Any,
    val properties: Map<String, Any?> = emptyMap(),
)

@JsonInclude(NON_NULL)
data class Operation(
    val op: Op,
    val edge: Edge? = null,
    val vertex: Vertex? = null,
)

data class Key(
    val source: Any,
    val target: Any,
)

data class Event(
    val op: Op,
    val key: Key,
    val version: Long,
    val properties: Map<String, Any?>,
)

fun Schema.event(operation: Operation): Event {
    val item = item(operation)
    val event = Event(operation.op, key(item.id, item.source, item.target), item.version, cast(item))
    check(event)
    return event
}

fun Schema.key(
    id: Any? = null,
    source: Any? = null,
    target: Any? = null,
): Key =
    when (this) {
        is Schema.MultiEdge -> {
            val key = this.id.cast("id", id)
            Key(key, key)
        }

        is Schema.Vertex -> {
            require(id.toString() != NO_TARGET) { "Vertex id '$NO_TARGET' is reserved" }
            Key(this.id.cast("id", id), NO_TARGET)
        }

        is Schema.Linked -> {
            Key(this.source.cast("source", source), this.target.cast("target", target))
        }
    }

fun Schema.node(
    value: Any,
    direction: Direction,
): Any =
    when (this) {
        is Schema.Linked -> if (direction == Direction.OUT) source.cast("source", value) else target.cast("target", value)
        is Schema.Vertex -> throw IllegalArgumentException("A vertex has no source or target")
    }

private const val NO_TARGET = "-"

private fun Schema.item(operation: Operation): Edge =
    when (this) {
        is Schema.Linked -> {
            requireNotNull(operation.edge) { "This collection stores edges, but the operation has no 'edge'" }
        }

        is Schema.Vertex -> {
            val vertex = requireNotNull(operation.vertex) { "This collection stores vertices, but the operation has no 'vertex'" }
            Edge(vertex.version, vertex.id, properties = vertex.properties)
        }
    }

private fun Schema.cast(item: Edge): Map<String, Any?> =
    item.properties.mapValues { (name, value) -> value?.let { typeOfProperty(name).cast(name, it) } } +
        if (this is Schema.MultiEdge) {
            listOfNotNull(
                item.source?.let { SOURCE to source.cast("source", it) },
                item.target?.let { TARGET to target.cast("target", it) },
            )
        } else {
            emptyList()
        }

private fun Schema.check(event: Event) =
    when (event.op) {
        Op.INSERT -> {
            required.forEach { require(event.properties[it] != null) { "Property '$it' is required" } }
        }

        Op.UPDATE -> {
            require(this !is Schema.ImmutableEdge) { "An immutable edge cannot be updated" }
            required.forEach { require(event.properties.getOrDefault(it, it) != null) { "Property '$it' cannot be null" } }
        }

        Op.DELETE -> {
            if (this is Schema.ImmutableEdge) {
                indexes.flatMap { it.fields }.map { it.name }.filterNot { it in SYSTEM_FIELDS }.forEach {
                    require(it in event.properties) { "Deleting an immutable edge needs its index property '$it'" }
                }
            } else {
                Unit
            }
        }
    }

private val Schema.required: List<String>
    get() = names - properties.filter { it.nullable }.map { it.name }.toSet()

private fun Field.cast(
    name: String,
    value: Any?,
): Any = type.cast(name, requireNotNull(value) { "'$name' is required" })

internal fun Type.cast(
    name: String,
    value: Any,
): Any =
    runCatching { cast(value) }
        .getOrElse { throw IllegalArgumentException("'$name' must be ${toString().lowercase()}, got '$value'", it) }
