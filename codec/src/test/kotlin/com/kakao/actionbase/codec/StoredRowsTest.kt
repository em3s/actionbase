package com.kakao.actionbase.codec

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import com.kakao.actionbase.test.yaml
import org.junit.jupiter.api.Assertions.assertEquals
import java.util.TreeMap

class StoredRowsTest {
    @ObjectSourceParameterizedTest
    @ObjectSource(file = "stored-rows.yaml")
    fun `rows are byte for byte what v3 left in HBase`(
        given: Collection,
        `when`: List<Operation>,
        then: Map<String, String>,
    ) = given.write(`when`).shouldBe(then)

    data class Collection(
        val name: String,
        @field:JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
        @field:JsonSubTypes(
            JsonSubTypes.Type(Schema.Edge::class, name = "edge"),
            JsonSubTypes.Type(Schema.MultiEdge::class, name = "multiEdge"),
            JsonSubTypes.Type(Schema.ImmutableEdge::class, name = "immutableEdge"),
            JsonSubTypes.Type(Schema.Vertex::class, name = "vertex"),
        )
        val schema: Schema,
    )

    private fun Collection.write(operations: List<Operation>): Map<String, String> =
        Layout(name, schema)
            .let { layout ->
                operations.fold(TreeMap<String, ByteArray>()) { rows, operation -> rows.apply { layout.write(this, operation) } }
            }.mapValues { it.value.hex() }

    private fun Layout.write(
        rows: MutableMap<String, ByteArray>,
        operation: Operation,
    ) = schema
        .event(operation.withJson())
        .let { event ->
            if (schema is Schema.ImmutableEdge) {
                append(event)
            } else {
                (rows[stateKey(event.key).hex()]?.let(::decodeState) ?: State()).let { change(event.key, it, next(it, event)) }
            }
        }.forEach { rows.apply(it) }

    private fun MutableMap<String, ByteArray>.apply(write: Write) {
        when (write) {
            is Write.Put -> put(write.key.hex(), write.value)
            is Write.Delete -> remove(write.key.hex())
            is Write.Increment -> merge(write.key.hex(), write.delta.bytes()) { a, b -> (a.long() + b.long()).bytes() }
        }
    }

    private fun Operation.withJson(): Operation =
        copy(edge = edge?.run { copy(properties = properties.mapValues { (_, value) -> if (value is Map<*, *>) json(value) else value }) })

    private fun json(value: Any): Json =
        Json(
            com.fasterxml.jackson.databind
                .ObjectMapper()
                .writeValueAsString(value),
        )

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    private fun ByteArray.long(): Long = fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }

    private fun Long.bytes(): ByteArray = ByteArray(8) { (this ushr 8 * (7 - it)).toByte() }

    private fun Map<String, String>.shouldBe(expected: Map<String, String>) =
        assertEquals(yaml.writeValueAsString(expected.toSortedMap()), yaml.writeValueAsString(this))
}
