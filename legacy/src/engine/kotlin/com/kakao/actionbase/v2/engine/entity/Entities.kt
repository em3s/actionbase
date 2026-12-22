package com.kakao.actionbase.v2.engine.entity

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode
import com.kakao.actionbase.v2.core.code.Index
import com.kakao.actionbase.v2.core.edge.TraceEdge
import com.kakao.actionbase.v2.core.code.Cache
import com.kakao.actionbase.v2.core.metadata.DirectionType
import com.kakao.actionbase.v2.core.metadata.Group
import com.kakao.actionbase.v2.core.metadata.LabelType
import com.kakao.actionbase.v2.core.metadata.MutationMode
import com.kakao.actionbase.v2.core.types.EdgeSchema
import com.kakao.actionbase.v2.engine.metadata.StorageType
import legacy.Names

data class ServiceEntity(
    override val active: Boolean,
    override val name: EntityName,
    val desc: String,
) : EdgeEntity {
    @get:JsonProperty("name")
    override val fullName: String get() = name.nameNotNull

    override fun toEdge(): TraceEdge = name.toTraceEdge(props = mapOf("desc" to desc))
}

data class StorageEntity(
    override val active: Boolean,
    override val name: EntityName,
    val desc: String,
    val type: StorageType,
    val conf: JsonNode,
) : EdgeEntity {
    override fun toEdge(): TraceEdge = name.toTraceEdge(props = mapOf("desc" to desc))
}

data class AliasEntity(
    override val active: Boolean,
    override val name: EntityName,
    val desc: String,
    @JsonIgnore
    val target: EntityName,
    val label: LabelEntity? = null,
) : EdgeEntity {
    @get:JsonProperty("target")
    val targetName: String get() = target.fullQualifiedName

    override fun toEdge(): TraceEdge = name.toTraceEdge(props = mapOf("desc" to desc))
}

data class LabelEntity(
    override val active: Boolean,
    override val name: EntityName,
    val desc: String,
    val type: LabelType,
    val schema: EdgeSchema,
    val dirType: DirectionType,
    val storage: String,
    val indices: List<Index> = emptyList(),
    val groups: List<Group> = emptyList(),
    val caches: List<Cache> = emptyList(),
    val event: Boolean = false,
    val readOnly: Boolean = false,
    val mode: MutationMode = MutationMode.SYNC,
) : EdgeEntity {
    @JsonIgnore
    val id = Names.code(name.fullQualifiedName)

    override fun toEdge(): TraceEdge = name.toTraceEdge(props = mapOf("desc" to desc))

    companion object {
        @JvmStatic
        @JsonCreator
        fun create(
            @JsonProperty("active", required = false) active: Boolean = true,
            @JsonProperty("name") fullName: String,
            @JsonProperty("desc") desc: String,
            @JsonProperty("type") type: LabelType,
            @JsonProperty("schema") schema: EdgeSchema,
            @JsonProperty("dirType") dirType: DirectionType,
            @JsonProperty("storage") storage: String,
            @JsonProperty("groups", required = false) groups: List<Group> = emptyList(),
            @JsonProperty("indices", required = false) indices: List<Index> = emptyList(),
            @JsonProperty("caches", required = false) caches: List<Cache> = emptyList(),
            @JsonProperty("event", required = false) event: Boolean = false,
            @JsonProperty("readOnly", required = false) readOnly: Boolean = false,
            @JsonProperty("mode", required = false) mode: MutationMode = MutationMode.SYNC,
        ) = LabelEntity(active, EntityName.of(fullName), desc, type, schema, dirType, storage, indices, groups, caches, event, readOnly, mode)
    }
}
