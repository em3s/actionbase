package com.kakao.actionbase.codec

enum class Comparison { EQ, IN, GT, GTE, LT, LTE, BT }

data class Condition(
    val field: String,
    val comparison: Comparison,
    val values: List<Any>,
) {
    fun matches(value: Any?): Boolean {
        if (value !is Comparable<*>) return false
        val low = compareValues(value, values.first() as Comparable<*>)
        val high = compareValues(value, values.last() as Comparable<*>)
        return when (comparison) {
            Comparison.EQ, Comparison.IN -> value in values
            Comparison.GT -> low > 0
            Comparison.GTE -> low >= 0
            Comparison.LT -> low < 0
            Comparison.LTE -> low <= 0
            Comparison.BT -> low >= 0 && high <= 0
        }
    }
}

fun Schema.ranges(text: String?): List<Condition> = conditions(text, ::typeInIndex)

fun Schema.filters(text: String?): List<Condition> = conditions(text, ::typeOf)

private fun conditions(
    text: String?,
    typeOf: (String) -> Type,
): List<Condition> =
    text
        .orEmpty()
        .split(";")
        .filter { it.isNotBlank() }
        .map { condition ->
            val parts = condition.split(":", limit = 3)
            require(parts.size == 3) { "A condition looks like field:op:value, got '$condition'" }
            val (field, operator, value) = parts
            Condition(field, comparison(operator), values(field, typeOf(field), comparison(operator), value))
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
): KeyRange {
    val names = index.fields.map { it.name }
    val follows = conditions.map { it.field } == names.take(conditions.size)
    val onlyLastIsOpen = conditions.dropLast(1).all { it.comparison == Comparison.EQ }
    require(follows) { "The range of index '${index.name}' must follow its fields in order: $names" }
    require(onlyLastIsOpen) { "Only the last field of a range can use an operator other than eq" }

    val head = indexHead(index, node, direction)
    val range =
        conditions
            .zip(index.fields)
            .fold(KeyRange(head, head.successor())) { range, (condition, field) -> range.narrow(condition, field.order) }
    return if (after == null) range else range.startAfter(head + after)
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
    type: Type,
    comparison: Comparison,
    text: String,
): List<Any> =
    when (comparison) {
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
): KeyRange {
    val (low, high) = condition.bounds()
    val (first, last) = if (order == Order.ASC) low to high else high to low
    return KeyRange(
        first?.let { if (it.inclusive) key(it.value, order) else key(it.value, order).successor() } ?: firstValue(order),
        last?.let { if (it.inclusive) key(it.value, order).successor() else key(it.value, order) } ?: afterLastValue(order),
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
