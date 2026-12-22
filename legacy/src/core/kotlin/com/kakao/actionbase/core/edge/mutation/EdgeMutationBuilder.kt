package com.kakao.actionbase.core.edge.mutation

import com.kakao.actionbase.codec.Directions
import com.kakao.actionbase.codec.Index as V4Index
import com.kakao.actionbase.codec.IndexField as V4IndexField
import com.kakao.actionbase.codec.Key
import com.kakao.actionbase.codec.Property
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.State
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.core.codec.XXHash32Wrapper
import com.kakao.actionbase.core.codec.toV4
import com.kakao.actionbase.core.edge.mapper.EdgeCountRecordMapper
import com.kakao.actionbase.core.edge.mapper.EdgeIndexRecordMapper
import com.kakao.actionbase.core.edge.mapper.EdgeStateRecordMapper
import com.kakao.actionbase.core.edge.mapper.toV4
import com.kakao.actionbase.core.edge.record.EdgeStateRecord
import com.kakao.actionbase.core.metadata.common.Cache
import com.kakao.actionbase.core.metadata.common.DirectionType
import com.kakao.actionbase.core.metadata.common.Group
import com.kakao.actionbase.core.metadata.common.Index
import legacy.layout
import legacy.properties
import legacy.text

/** Runs Layout.change and turns the v4 writes back into v3 records. Groups and caches are gone in v4 and are ignored. */
object EdgeMutationBuilder {
    const val MULTI_EDGE_ID_FIELD_NAME = "id"
    const val MULTI_EDGE_SOURCE_FIELD_NAME = "_source"
    const val MULTI_EDGE_TARGET_FIELD_NAME = "_target"
    val MULTI_EDGE_ID_CODE = XXHash32Wrapper.default.stringHash(MULTI_EDGE_ID_FIELD_NAME)
    val MULTI_EDGE_SOURCE_CODE = XXHash32Wrapper.default.stringHash(MULTI_EDGE_SOURCE_FIELD_NAME)
    val MULTI_EDGE_TARGET_CODE = XXHash32Wrapper.default.stringHash(MULTI_EDGE_TARGET_FIELD_NAME)

    fun buildForUniqueEdge(
        before: EdgeStateRecord,
        after: EdgeStateRecord,
        directionType: DirectionType,
        indexes: List<Index>,
        groups: List<Group>,
        caches: List<Cache>,
    ) = build(before, after) { Schema.Edge(text, text, it, directionType.toV4(), indexes.map(::toV4)) }

    fun buildForMultiEdge(
        before: EdgeStateRecord,
        after: EdgeStateRecord,
        directionType: DirectionType,
        indexes: List<Index>,
        groups: List<Group>,
        caches: List<Cache>,
    ) = build(before, after) { Schema.MultiEdge(text, text, text, it, directionType.toV4(), indexes.map(::toV4)) }

    fun buildForImmutableEdge(
        before: EdgeStateRecord,
        after: EdgeStateRecord,
        directionType: DirectionType,
        indexes: List<Index>,
        groups: List<Group>,
    ) = build(before, after) { Schema.ImmutableEdge(text, text, it, directionType.toV4(), indexes.map(::toV4)) }

    fun buildForVertex(
        before: EdgeStateRecord,
        after: EdgeStateRecord,
    ) = build(before, after) { Schema.Vertex(text, it) }

    private fun build(
        before: EdgeStateRecord,
        after: EdgeStateRecord,
        schemaOf: (List<Property>) -> Schema,
    ): EdgeMutationRecords {
        val old = before.value.toV4()
        val new = after.value.toV4()
        val schema = schemaOf(properties(old.properties.keys + new.properties.keys - setOf("_source", "_target")))
        val writes = layout(after.key.tableCode, schema).change(Key(after.key.source, after.key.target), old, new)
        val (states, indexes) = writes.filterIsInstance<Write.Put>().run { take(1) to drop(1) }
        val index = EdgeIndexRecordMapper.create().decoder
        return EdgeMutationRecords(
            status = status(old, new),
            acc = new.active.compareTo(old.active).toLong(),
            stateRecord = states.map { EdgeStateRecordMapper.create().decoder.decode(it.key, it.value) }.singleOrNull() ?: after,
            createIndexRecords = indexes.map { index.decode(it.key, it.value) },
            deleteIndexRecordKeys = writes.filterIsInstance<Write.Delete>().map { index.decodeKey(it.key) },
            countRecords = writes.filterIsInstance<Write.Increment>().map { EdgeCountRecordMapper.create().decoder.decode(it.key, it.delta) },
        )
    }

    private fun status(
        before: State,
        after: State,
    ): String =
        Class
            .forName("com.kakao.actionbase.engine.data.MutationsKt")
            .getDeclaredMethod("status", State::class.java, State::class.java)
            .apply { isAccessible = true }
            .invoke(null, before, after)
            .toString()
}

fun DirectionType.toV4(): Directions = Directions.valueOf(name)

fun toV4(index: Index) = V4Index(index.index, index.fields.map { V4IndexField(it.field, it.order.toV4()) })
