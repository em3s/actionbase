package com.kakao.actionbase.codec

import java.io.ByteArrayOutputStream

enum class Order { ASC, DESC }

data class Json(
    val text: String,
)

internal class RowWriter {
    private val bytes = ByteArrayOutputStream(128)

    fun put(
        value: Any?,
        order: Order = Order.ASC,
    ): RowWriter = apply { bytes.write(value.ordered().let { if (order == Order.DESC) it.inverted() else it }) }

    fun raw(value: ByteArray): RowWriter = apply { bytes.write(value) }

    fun toByteArray(): ByteArray = bytes.toByteArray()

    private fun ByteArrayOutputStream.write(value: ByteArray) = write(value, 0, value.size)
}

internal class RowReader(
    private val bytes: ByteArray,
    private var at: Int = 0,
) {
    fun hasNext(): Boolean = at < bytes.size

    fun next(): Any? {
        val mask = if (bytes[at] < 0) -1 else 0
        return when (val header = byte(mask)) {
            NULL -> null
            FALSE -> false
            TRUE -> true
            INT8 -> signed(1, mask).toByte()
            INT16 -> signed(2, mask).toShort()
            INT32 -> signed(4, mask).toInt()
            INT64 -> signed(8, mask)
            FLOAT32 -> Float.fromBits(bits(4, mask).toInt().let { it xor (it.inv() shr 31 or Int.MIN_VALUE) })
            FLOAT64 -> Double.fromBits(bits(8, mask).let { it xor (it.inv() shr 63 or Long.MIN_VALUE) })
            STRING -> text(mask)
            JSON -> Json(text(mask))
            else -> error("Unknown value header $header at ${at - 1}")
        }
    }

    fun <T> read(): T =
        @Suppress("UNCHECKED_CAST")
        (next() as T)

    fun remaining(): List<Any?> = buildList { while (hasNext()) add(next()) }

    private fun byte(mask: Int): Int = bytes[at++].toInt() xor mask

    private fun bits(
        size: Int,
        mask: Int,
    ): Long = (1..size).fold(0L) { acc, _ -> (acc shl 8) or (byte(mask).toLong() and 0xFF) }

    private fun signed(
        size: Int,
        mask: Int,
    ): Long = bits(size, mask) xor signOf(size)

    private fun text(mask: Int): String =
        generateSequence { byte(mask).takeIf { it != 0 }?.toByte() }
            .toList()
            .toByteArray()
            .toString(Charsets.UTF_8)
}

private const val NULL = 5
private const val INT8 = 41
private const val INT16 = 42
private const val INT32 = 43
private const val INT64 = 44
private const val FLOAT32 = 48
private const val FLOAT64 = 49
private const val JSON = 50
private const val STRING = 52
private const val FALSE = 53
private const val TRUE = 54

private fun Any?.ordered(): ByteArray =
    when (this) {
        null -> byteArrayOf(NULL.toByte())
        false -> byteArrayOf(FALSE.toByte())
        true -> byteArrayOf(TRUE.toByte())
        is Byte -> signed(INT8, 1, toLong())
        is Short -> signed(INT16, 2, toLong())
        is Int -> signed(INT32, 4, toLong())
        is Long -> signed(INT64, 8, this)
        is Float -> fixed(FLOAT32, 4, toRawBits().let { it xor (it shr 31 or Int.MIN_VALUE) }.toLong())
        is Double -> fixed(FLOAT64, 8, toRawBits().let { it xor (it shr 63 or Long.MIN_VALUE) })
        is String -> text(STRING, this)
        is Json -> text(JSON, text)
        else -> throw IllegalArgumentException("Unsupported value type ${javaClass.name}")
    }

private fun signOf(size: Int): Long = 1L shl (8 * size - 1)

private fun signed(
    header: Int,
    size: Int,
    value: Long,
): ByteArray = fixed(header, size, value xor signOf(size))

private fun fixed(
    header: Int,
    size: Int,
    bits: Long,
): ByteArray = ByteArray(size + 1) { if (it == 0) header.toByte() else (bits ushr 8 * (size - it)).toByte() }

internal fun checkText(text: String) = require('\u0000' !in text) { "Text must not contain the null character" }

private fun text(
    header: Int,
    text: String,
): ByteArray {
    checkText(text)
    return byteArrayOf(header.toByte()) + text.toByteArray() + 0
}

private fun ByteArray.inverted(): ByteArray = ByteArray(size) { this[it].toInt().inv().toByte() }
