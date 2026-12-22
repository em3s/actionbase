package com.kakao.actionbase.core.edge.mapper

import com.kakao.actionbase.codec.Key
import com.kakao.actionbase.codec.Layout
import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.RowWriter
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.State
import com.kakao.actionbase.codec.Versioned
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.core.codec.buffer
import com.kakao.actionbase.core.codec.getValueOrNull
import com.kakao.actionbase.core.codec.hasRemaining
import com.kakao.actionbase.core.codec.orderOf
import com.kakao.actionbase.core.codec.toV4
import com.kakao.actionbase.core.edge.record.EdgeCacheRecord
import com.kakao.actionbase.core.edge.record.EdgeCountRecord
import com.kakao.actionbase.core.edge.record.EdgeGroupRecord
import com.kakao.actionbase.core.edge.record.EdgeIndexRecord
import com.kakao.actionbase.core.edge.record.EdgeStateRecord
import com.kakao.actionbase.core.metadata.common.Direction
import com.kakao.actionbase.core.state.StateValue
import com.kakao.actionbase.core.storage.HBaseRecord
import legacy.Names
import legacy.codedLayout
import legacy.head
import legacy.layout
import legacy.parts
import legacy.properties
import legacy.text
import legacy.v4Value
import java.nio.ByteBuffer
import com.kakao.actionbase.codec.Direction as V4Direction
import com.kakao.actionbase.codec.Index as V4Index
import com.kakao.actionbase.codec.IndexField as V4IndexField

private const val SALT = 4
private val coded = codedLayout()

private fun keyParts(key: ByteArray): List<Any?> = parts(key.copyOfRange(SALT, key.size))

fun EdgeStateRecord.Value.toV4(): State =
    State(active, version, createdAt, deletedAt, properties.entries.associate { (code, it) -> Names.of(code) to Versioned(it.version, it.value.v4Value()) })

class EdgeStateRecordMapper private constructor() {
    val encoder = Encoder()
    val decoder = Decoder()

    companion object {
        @JvmStatic
        fun create() = EdgeStateRecordMapper()
    }

    class Encoder {
        fun encode(record: EdgeStateRecord) = HBaseRecord(key = encodeKey(record.key), value = encodeValue(record.value))

        fun encodeKey(key: EdgeStateRecord.Key): ByteArray =
            layout(key.tableCode, Schema.Edge(text, text)).stateKey(Key(key.source, key.target))

        fun encodeValue(value: EdgeStateRecord.Value): ByteArray =
            (Layout("", Schema.Vertex(text)).change(Key("", "-"), State(), value.toV4()).first() as Write.Put).value
    }

    class Decoder {
        fun decode(
            key: ByteArray,
            value: ByteArray,
        ) = EdgeStateRecord(decodeKey(key), decodeValue(value))

        fun decodeKey(key: ByteArray): EdgeStateRecord.Key {
            val (source, tableCode, _, target) = keyParts(key)
            return EdgeStateRecord.Key.of(source!!, tableCode as Int, target!!)
        }

        fun decodeValue(value: ByteArray): EdgeStateRecord.Value =
            coded.decodeState(value).run {
                EdgeStateRecord.Value(
                    active,
                    version,
                    createdAt,
                    deletedAt,
                    properties.entries.associate { (code, it) -> code.toInt() to StateValue(it.version, it.value) },
                )
            }
    }
}

class EdgeIndexRecordMapper private constructor() {
    val encoder = Encoder()
    val decoder = Decoder()

    companion object {
        @JvmStatic
        fun create() = EdgeIndexRecordMapper()
    }

    class Encoder {
        fun encode(record: EdgeIndexRecord) = HBaseRecord(key = encodeKey(record.key), value = encodeValue(record.value))

        /** The index code of a v3 key has no name, so the key cannot come from Layout.change. Head and values are still v4's. */
        fun encodeKey(key: EdgeIndexRecord.Key): ByteArray =
            RowWriter()
                .raw(encodeKeyPrefix(key.prefix))
                .apply { key.suffix.restIndexValues.forEach { put(it.value.v4Value(), it.order.toV4()) } }
                .put(key.suffix.directedTarget)
                .toByteArray()

        fun encodeKeyPrefix(prefix: EdgeIndexRecord.Key.Prefix): ByteArray =
            layout(prefix.tableCode, Schema.Edge(text, text))
                .head(prefix.directedSource, prefix.recordTypeCode)
                .put(prefix.direction.code)
                .put(prefix.indexCode)
                .apply { prefix.indexValues.forEach { put(it.value.v4Value(), it.order.toV4()) } }
                .toByteArray()

        fun encodeValue(edge: EdgeIndexRecord.Value): ByteArray {
            val values = edge.properties.entries.associate { (code, value) -> Names.of(code) to Versioned(edge.version, value.v4Value()) }
            val schema = Schema.Edge(text, text, properties(values.keys), indexes = listOf(V4Index("i", listOf(V4IndexField("version")))))
            val writes = Layout("", schema).change(Key("s", "t"), State(), State(true, edge.version, edge.version, null, values))
            return (writes[1] as Write.Put).value
        }
    }

    class Decoder {
        fun decode(
            key: ByteArray,
            value: ByteArray,
        ) = EdgeIndexRecord(decodeKey(key), decodeValue(value))

        fun decodeKey(key: ByteArray): EdgeIndexRecord.Key {
            val buffer = key.copyOfRange(SALT, key.size).buffer()
            val (source, tableCode, _, direction, indexCode) = List(5) { buffer.getValueOrNull<Any>() }
            val values =
                buildList {
                    while (buffer.hasRemaining()) {
                        val order = orderOf(buffer.peek())
                        add(EdgeIndexRecord.Key.IndexValue(buffer.getValueOrNull<Any>(), order))
                    }
                }
            return EdgeIndexRecord.Key(
                EdgeIndexRecord.Key.Prefix.of(tableCode as Int, source!!, Direction.of(direction as Byte), indexCode as Int, values.dropLast(1)),
                EdgeIndexRecord.Key.Suffix(emptyList(), values.last().value!!),
            )
        }

        fun decodeValue(value: ByteArray): EdgeIndexRecord.Value {
            val names = parts(value).drop(1).chunked(2) { it[0].toString() }
            val any = coded.indexHead(V4Index("i", listOf(V4IndexField("version"))), "s", V4Direction.OUT)
            val edge = codedLayout(names).decodeEdge(Row(RowWriter().raw(any).put(0L).put("t").toByteArray(), value))
            return EdgeIndexRecord.Value(edge.version, edge.properties.mapKeys { it.key.toInt() })
        }

        private fun codedLayout(names: List<String>): Layout =
            Layout("", Schema.Edge(text, text, properties(names))).also { layout ->
                val field = Layout::class.java.getDeclaredField("names").apply { isAccessible = true }
                field.set(layout, field.get(coded))
            }
    }
}

class EdgeCountRecordMapper private constructor() {
    val encoder = Encoder()
    val decoder = Decoder()

    companion object {
        @JvmStatic
        fun create() = EdgeCountRecordMapper()
    }

    class Encoder {
        fun encodeKey(key: EdgeCountRecord.Key): ByteArray =
            layout(key.tableCode, Schema.Edge(text, text))
                .countKey(key.directedSource, V4Direction.entries.first { it.code == key.direction.code })
    }

    class Decoder {
        fun decode(
            key: ByteArray,
            value: Long,
        ) = EdgeCountRecord(decodeKey(key), value)

        fun decodeKey(key: ByteArray): EdgeCountRecord.Key {
            val (source, tableCode, _, direction) = keyParts(key)
            return EdgeCountRecord.Key.of(source!!, tableCode as Int, Direction.of(direction as Byte))
        }

        fun decodeValue(value: ByteArray): Long = ByteBuffer.wrap(value).long
    }
}

private fun removed(): Nothing = throw UnsupportedOperationException("Group and cache rows were removed in v4")

class EdgeGroupRecordMapper private constructor() {
    val decoder = Decoder()

    companion object {
        @JvmStatic
        fun create() = EdgeGroupRecordMapper()
    }

    class Decoder {
        fun decode(
            key: ByteArray,
            qualifier: ByteArray,
            value: ByteArray,
        ): EdgeGroupRecord = removed()
    }
}

class EdgeCacheRecordMapper private constructor() {
    val decoder = Decoder()

    companion object {
        @JvmStatic
        fun create() = EdgeCacheRecordMapper()
    }

    class Decoder {
        fun decode(
            key: ByteArray,
            qualifier: ByteArray,
            value: ByteArray,
        ): EdgeCacheRecord = removed()
    }
}
