package com.kakao.actionbase.engine

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonRawValue
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME
import com.fasterxml.jackson.annotation.JsonValue
import com.kakao.actionbase.codec.Json
import com.kakao.actionbase.codec.Schema
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

val json: JsonMapper =
    JsonMapper
        .builder()
        .addModule(kotlinModule())
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
        .enable(EnumFeature.WRITE_ENUMS_TO_LOWERCASE)
        .addMixIn(Json::class.java, JsonMixin::class.java)
        .addMixIn(Schema::class.java, SchemaMixin::class.java)
        .addMixIn(Schema.Vertex::class.java, VertexMixin::class.java)
        .build()

private interface JsonMixin {
    @JsonValue
    @JsonRawValue
    fun getText(): String
}

@JsonTypeInfo(use = NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(Schema.Edge::class, name = "edge"),
    JsonSubTypes.Type(Schema.MultiEdge::class, name = "multiEdge"),
    JsonSubTypes.Type(Schema.ImmutableEdge::class, name = "immutableEdge"),
    JsonSubTypes.Type(Schema.Vertex::class, name = "vertex"),
)
private interface SchemaMixin

@JsonIgnoreProperties("direction", "indexes")
private interface VertexMixin

val Schema.kind: String
    get() =
        when (this) {
            is Schema.Edge -> "edge"
            is Schema.MultiEdge -> "multiEdge"
            is Schema.ImmutableEdge -> "immutableEdge"
            is Schema.Vertex -> "vertex"
        }
