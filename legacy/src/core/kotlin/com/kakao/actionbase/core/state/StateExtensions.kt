package com.kakao.actionbase.core.state

import com.kakao.actionbase.codec.Versioned
import legacy.mark
import com.kakao.actionbase.codec.State as V4State

fun State.transit(
    event: Event,
    fields: AbstractSchema,
    insertMerge: Boolean = false,
): State {
    if (insertMerge) throw UnsupportedOperationException("INSERT_MERGE has no counterpart in v4")
    val op = event.type.name
    val next =
        legacy.transit(
            V4State(active, version, createdAt, deletedAt, properties.mapValues { (_, it) -> Versioned(it.version, it.value.takeUnless(SpecialStateValue::isSpecialStateValue)) }),
            op,
            event.version,
            event.properties,
            fields.names.associateWith(fields::isNullable),
        )
    return State(
        next.active,
        next.version,
        next.createdAt,
        next.deletedAt,
        next.properties.mapValues { (name, it) -> StateValue(it.version, mark(properties[name]?.value, next, name, op, event.version, event.properties)) },
    )
}
