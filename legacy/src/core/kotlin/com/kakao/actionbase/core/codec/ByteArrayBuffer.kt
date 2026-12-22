package com.kakao.actionbase.core.codec

import com.kakao.actionbase.codec.RowReader
import com.kakao.actionbase.codec.RowWriter
import com.kakao.actionbase.core.java.codec.common.hbase.Order
import com.kakao.actionbase.core.java.codec.common.hbase.SimplePositionedMutableByteRange
import legacy.v4Value
import com.kakao.actionbase.codec.Order as V4Order

typealias ByteArrayBuffer = SimplePositionedMutableByteRange

fun Order.toV4(): V4Order = if (this == Order.ASC) V4Order.ASC else V4Order.DESC

fun orderOf(header: Byte): Order = if (header < 0) Order.DESC else Order.ASC

fun encode(
    value: Any?,
    order: Order,
): ByteArray = RowWriter().put(value.v4Value(), order.toV4()).toByteArray()

fun ByteArrayBuffer.putValue(
    value: Any?,
    order: Order = Order.ASC,
): ByteArrayBuffer = apply { put(encode(value, order)) }

fun <T> ByteArrayBuffer.getValue(): T = getValueOrNull() ?: throw IllegalStateException("value must not be null.")

@Suppress("UNCHECKED_CAST")
fun <T> ByteArrayBuffer.getValueOrNull(): T? {
    val order = orderOf(peek())
    return (RowReader(bytes, position).next() as T?).also { setPosition(position + encode(it, order).size) }
}

fun ByteArrayBuffer.hasRemaining(): Boolean = remaining > 0

fun ByteArray.buffer(): ByteArrayBuffer = ByteArrayBuffer(this)
