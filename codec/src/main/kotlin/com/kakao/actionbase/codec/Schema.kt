package com.kakao.actionbase.codec

enum class Type {
    BOOLEAN,
    BYTE,
    SHORT,
    INT,
    LONG,
    FLOAT,
    DOUBLE,
    STRING,
    OBJECT,
    ;

    fun cast(value: Any): Any =
        when (this) {
            BOOLEAN -> value.toString().toBooleanStrict()
            BYTE -> value.toString().toByte()
            SHORT -> value.toString().toShort()
            INT -> value.toString().toInt()
            LONG -> value.toString().toLong()
            FLOAT -> value.toString().toFloat().also { require(it.isFinite()) { "expected a finite number" } }
            DOUBLE -> value.toString().toDouble().also { require(it.isFinite()) { "expected a finite number" } }
            STRING -> value.also { require(it !is Map<*, *> && it !is Iterable<*>) { "expected a string" } }.toString().also(::checkText)
            OBJECT -> requireNotNull(value as? Json) { "expected a JSON value" }
        }
}

enum class Direction(
    val code: Byte,
) {
    OUT(2),
    IN(3),
}

enum class Directions(
    val each: List<Direction>,
) {
    OUT(listOf(Direction.OUT)),
    IN(listOf(Direction.IN)),
    BOTH(listOf(Direction.OUT, Direction.IN)),
}

data class Field(
    val type: Type,
    val description: String = "",
) {
    init {
        require(type == Type.STRING || type == Type.LONG) { "id, source and target must be string or long, got $type" }
    }
}

data class Property(
    val name: String,
    val type: Type,
    val nullable: Boolean = true,
    val description: String = "",
)

data class Index(
    val name: String,
    val fields: List<IndexField>,
    val description: String = "",
)

data class IndexField(
    val name: String,
    val order: Order = Order.ASC,
)

sealed interface Schema {
    val properties: List<Property>
    val direction: Directions get() = Directions.OUT
    val indexes: List<Index> get() = emptyList()

    sealed interface Linked : Schema {
        val source: Field
        val target: Field
    }

    data class Edge(
        override val source: Field,
        override val target: Field,
        override val properties: List<Property> = emptyList(),
        override val direction: Directions = Directions.BOTH,
        override val indexes: List<Index> = emptyList(),
    ) : Linked {
        init {
            checkFields()
        }
    }

    data class MultiEdge(
        val id: Field,
        override val source: Field,
        override val target: Field,
        override val properties: List<Property> = emptyList(),
        override val direction: Directions = Directions.BOTH,
        override val indexes: List<Index> = emptyList(),
    ) : Linked {
        init {
            checkFields()
        }
    }

    data class ImmutableEdge(
        override val source: Field,
        override val target: Field,
        override val properties: List<Property> = emptyList(),
        override val direction: Directions = Directions.OUT,
        override val indexes: List<Index>,
    ) : Linked {
        init {
            checkFields()
            require(indexes.size == 1) { "An immutable edge needs exactly one index" }
            require(direction != Directions.BOTH) { "An immutable edge has a single direction, out or in" }
        }
    }

    data class Vertex(
        val id: Field,
        override val properties: List<Property> = emptyList(),
    ) : Schema {
        init {
            checkFields()
        }
    }
}

internal const val SOURCE = "_source"
internal const val TARGET = "_target"

private val RESERVED = setOf(SOURCE, TARGET)
internal val SYSTEM_FIELDS = setOf("version", "source", "target")

internal val Schema.names: List<String>
    get() = properties.map { it.name } + if (this is Schema.MultiEdge) listOf(SOURCE, TARGET) else emptyList()

internal fun Schema.typeOf(field: String): Type =
    when (this) {
        is Schema.Linked -> mapOf("version" to Type.LONG, "source" to source.type, "target" to target.type)
        is Schema.Vertex -> emptyMap()
    }[field] ?: typeOfProperty(field)

internal fun Schema.typeInIndex(field: String): Type =
    if (this is Schema.MultiEdge && field in setOf("source", "target")) id.type else typeOf(field)

internal fun Schema.typeOfProperty(name: String): Type =
    requireNotNull(properties.find { it.name == name }) { "Unknown property '$name'" }.type

private fun Schema.checkFields() {
    val names = properties.map { it.name }
    require(names.distinct().size == names.size) { "Property names must be unique: $names" }
    require(names.none { it in RESERVED }) { "Property names $RESERVED are reserved" }
    require(indexes.distinctBy { it.name }.size == indexes.size) { "Index names must be unique" }
    indexes.forEach { index ->
        require(index.fields.isNotEmpty()) { "Index '${index.name}' needs at least one field" }
        index.fields.forEach {
            require(it.name in names || it.name in SYSTEM_FIELDS) { "Index '${index.name}' uses unknown property '${it.name}'" }
        }
    }
}
