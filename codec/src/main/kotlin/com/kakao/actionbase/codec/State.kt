package com.kakao.actionbase.codec

data class Versioned(
    val version: Long,
    val value: Any?,
)

data class State(
    val active: Boolean = false,
    val version: Long = Long.MIN_VALUE,
    val createdAt: Long? = null,
    val deletedAt: Long? = null,
    val properties: Map<String, Versioned> = emptyMap(),
) {
    operator fun get(name: String): Any? = properties[name]?.value

    fun next(
        event: Event,
        names: List<String>,
    ): State =
        copy(
            version = maxOf(version, event.version),
            createdAt = createdAt.after(event, Op.INSERT, Op.DELETE),
            deletedAt = deletedAt.after(event, Op.DELETE, Op.INSERT),
            properties = names.mapNotNull { name -> properties[name].next(event, name)?.let { name to it } }.toMap(),
        ).run { copy(active = createdAt != null && createdAt > (deletedAt ?: Long.MIN_VALUE)) }
}

private fun Long?.after(
    event: Event,
    mine: Op,
    opposite: Op,
): Long? =
    when {
        event.op == mine -> maxOf(this ?: event.version, event.version)
        event.op == opposite && this == event.version -> null
        else -> this
    }

private fun Versioned?.next(
    event: Event,
    name: String,
): Versioned? =
    when {
        this != null && event.version < version -> this
        event.op == Op.DELETE -> Versioned(event.version, null)
        event.properties[name] != null -> Versioned(event.version, event.properties[name])
        event.op == Op.UPDATE && name !in event.properties -> this
        event.op == Op.INSERT && this?.version == event.version -> this
        else -> Versioned(event.version, null)
    }
