package com.kakao.actionbase.engine

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME
import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Index
import com.kakao.actionbase.codec.IndexField
import com.kakao.actionbase.codec.Layout
import com.kakao.actionbase.codec.Property
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type

enum class Mode { SYNC, ASYNC }

data class Audit(
    val revision: Long,
    val createdAt: Long,
    val createdBy: String,
    val updatedAt: Long,
    val updatedBy: String,
)

@JsonTypeInfo(use = NAME, property = "kind")
@JsonSubTypes(
    JsonSubTypes.Type(Database::class, name = "database"),
    JsonSubTypes.Type(Collection::class, name = "collection"),
    JsonSubTypes.Type(Alias::class, name = "alias"),
    JsonSubTypes.Type(Queue::class, name = "queue"),
)
sealed interface Definition {
    val database: String
    val description: String
    val active: Boolean
    val audit: Audit?

    @get:JsonIgnore
    val name: String?

    fun audited(audit: Audit): Definition

    fun checkReplaceable(next: Definition) = Unit
}

data class Database(
    override val database: String,
    override val description: String = "",
    override val active: Boolean = true,
    override val audit: Audit? = null,
) : Definition {
    override val name = null

    override fun audited(audit: Audit) = copy(audit = audit)
}

data class Collection(
    override val database: String,
    val collection: String,
    val schema: Schema,
    val storage: String = DEFAULT_STORAGE,
    val mode: Mode = Mode.SYNC,
    override val description: String = "",
    override val active: Boolean = true,
    override val audit: Audit? = null,
) : Definition {
    @get:JsonIgnore
    val layout by lazy { Layout("$database.$collection", schema) }

    override val name get() = collection

    override fun audited(audit: Audit) = copy(audit = audit)

    override fun checkReplaceable(next: Definition) {
        require(next is Collection && next.storage == storage) { "The storage of a collection cannot change" }
        require(next.schema.identity() == schema.identity()) { "The type, id, source and target of a collection cannot change" }
        schema.properties.forEach { old ->
            require(
                next.schema.properties.none { it.name == old.name && it.type != old.type },
            ) { "The type of property '${old.name}' cannot change" }
        }
    }

    private fun Schema.identity(): List<Any?> =
        listOf(this::class, (this as? Schema.Linked)?.source?.type, (this as? Schema.Linked)?.target?.type, direction, idType())

    private fun Schema.idType(): Type? =
        when (this) {
            is Schema.MultiEdge -> id.type
            is Schema.Vertex -> id.type
            else -> null
        }
}

data class Alias(
    override val database: String,
    val alias: String,
    val collection: String,
    override val description: String = "",
    override val active: Boolean = true,
    override val audit: Audit? = null,
) : Definition {
    override val name get() = alias

    override fun audited(audit: Audit) = copy(audit = audit)
}

data class Queue(
    override val database: String,
    val queue: String,
    val partitions: Int = 30,
    val storage: String = DEFAULT_STORAGE,
    override val description: String = "",
    override val active: Boolean = true,
    override val audit: Audit? = null,
) : Definition {
    init {
        require(partitions > 0) { "A queue needs at least one partition, got $partitions" }
    }

    @get:JsonIgnore
    val messages by lazy { Collection(database, queue, QUEUE_SCHEMA, storage, active = active) }

    override val name get() = queue

    override fun audited(audit: Audit) = copy(audit = audit)

    override fun checkReplaceable(next: Definition) =
        require(next is Queue && next.partitions == partitions && next.storage == storage) {
            "The partitions and storage of a queue cannot change"
        }
}

const val DEFAULT_STORAGE = "actionbase.data"
const val SEQ = "seq"
const val VALUE = "value"

private val QUEUE_SCHEMA =
    Schema.ImmutableEdge(
        source = Field(Type.LONG, "partition"),
        target = Field(Type.STRING, "message id"),
        properties = listOf(Property(SEQ, Type.LONG, nullable = false), Property(VALUE, Type.STRING, nullable = false)),
        indexes = listOf(Index(SEQ, listOf(IndexField(SEQ)))),
    )
