package com.kakao.actionbase.codec

enum class Comparison { EQ, IN, GT, GTE, LT, LTE, BT }

data class Condition(
    val field: String,
    val comparison: Comparison,
    val values: List<Any>,
) {
    @Suppress("UNCHECKED_CAST")
    fun matches(value: Any?): Boolean =
        (value as? Comparable<Any>).let { found ->
            found != null &&
                when (comparison) {
                    Comparison.EQ, Comparison.IN -> values.any { it == found }
                    Comparison.GT -> found > values[0]
                    Comparison.GTE -> found >= values[0]
                    Comparison.LT -> found < values[0]
                    Comparison.LTE -> found <= values[0]
                    Comparison.BT -> found >= values[0] && found <= values[1]
                }
        }
}

fun Schema.ranges(text: String?): List<Condition> = conditions(text, ::typeInIndex)

fun Schema.filters(text: String?): List<Condition> = conditions(text, ::typeOf)

private fun conditions(
    text: String?,
    typeOf: (String) -> Type,
): List<Condition> =
    text.orEmpty().split(";").filter { it.isNotBlank() }.map { condition ->
        condition.split(":", limit = 3).let { parts ->
            require(parts.size == 3) { "A condition looks like field:op:value, got '$condition'" }
            Condition(parts[0], comparison(parts[1]), values(parts[0], parts[1], parts[2], typeOf(parts[0])))
        }
    }

class KeyRange(
    val start: ByteArray,
    val stop: ByteArray,
)

fun Layout.range(
    index: Index,
    node: Any,
    direction: Direction,
    conditions: List<Condition> = emptyList(),
    after: ByteArray? = null,
): KeyRange =
    indexHead(index, node, direction).let { head ->
        require(conditions.map { it.field } == index.fields.take(conditions.size).map { it.name }) {
            "The range of index '${index.name}' must follow its fields in order: ${index.fields.map { it.name }}"
        }
        require(
            conditions.dropLast(1).all {
                it.comparison == Comparison.EQ
            },
        ) { "Only the last field of a range can use an operator other than eq" }
        conditions
            .zip(index.fields)
            .fold(KeyRange(head, head.successor())) { range, (condition, field) -> range.narrow(condition, field.order) }
            .let { if (after == null) it else it.startAfter(head + after) }
    }

fun Layout.cursor(
    index: Index,
    node: Any,
    direction: Direction,
    row: Row,
): ByteArray = row.key.drop(indexHead(index, node, direction).size).toByteArray()

object ByteOrder : Comparator<ByteArray> {
    override fun compare(
        a: ByteArray,
        b: ByteArray,
    ): Int =
        a.indices
            .firstOrNull { it >= b.size || a[it] != b[it] }
            ?.let { if (it >= b.size) 1 else (a[it].toInt() and 0xFF) - (b[it].toInt() and 0xFF) }
            ?: a.size.compareTo(b.size)
}

private fun values(
    field: String,
    operator: String,
    text: String,
    type: Type,
): List<Any> =
    when (comparison(operator)) {
        Comparison.IN -> text.split(",")
        Comparison.BT -> text.split(",").also { require(it.size == 2) { "bt needs two values, got '$text'" } }
        else -> listOf(text)
    }.map { type.cast(field, it) }

private fun comparison(name: String): Comparison =
    requireNotNull(Comparison.values().find { it.name.equals(name, ignoreCase = true) }) { "Unknown operator '$name'" }

private class Bound(
    val value: Any,
    val inclusive: Boolean,
)

private fun KeyRange.narrow(
    condition: Condition,
    order: Order,
): KeyRange =
    condition
        .bounds()
        .let { (low, high) ->
            if (order == Order.ASC) low to high else high to low
        }.let { (first, last) ->
            KeyRange(
                first?.let { key(it.value, order).run { if (it.inclusive) this else successor() } } ?: firstValue(order),
                last?.let { key(it.value, order).run { if (it.inclusive) successor() else this } } ?: afterLastValue(order),
            )
        }

private fun Condition.bounds(): Pair<Bound?, Bound?> =
    when (comparison) {
        Comparison.EQ -> Bound(values[0], true) to Bound(values[0], true)
        Comparison.GT -> Bound(values[0], false) to null
        Comparison.GTE -> Bound(values[0], true) to null
        Comparison.LT -> null to Bound(values[0], false)
        Comparison.LTE -> null to Bound(values[0], true)
        Comparison.BT -> Bound(values[0], true) to Bound(values[1], true)
        Comparison.IN -> throw IllegalArgumentException("A range cannot use in; use filter instead")
    }

private fun KeyRange.key(
    value: Any?,
    order: Order,
): ByteArray = RowWriter().raw(start).put(value, order).toByteArray()

private fun KeyRange.firstValue(order: Order): ByteArray = if (order == Order.ASC) key(null, order).successor() else start

private fun KeyRange.afterLastValue(order: Order): ByteArray = if (order == Order.ASC) stop else key(null, order)

private fun KeyRange.startAfter(key: ByteArray): KeyRange = KeyRange(maxOf(start, key + 0, ByteOrder), stop)

private fun ByteArray.successor(): ByteArray = copyOf(indexOfLast { it != (-1).toByte() } + 1).also { it[it.lastIndex]++ }
