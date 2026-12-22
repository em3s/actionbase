package com.kakao.actionbase.engine

import java.math.BigInteger
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference

private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val LENGTH = 26
private const val RANDOM_BITS = 80
private val random = SecureRandom()
private val last = AtomicReference(BigInteger.ZERO)

fun ulid(): String =
    last
        .updateAndGet { maxOf(it + BigInteger.ONE, candidate()) }
        .toString(ALPHABET.length)
        .padStart(LENGTH, '0')
        .map { ALPHABET[it.digitToInt(ALPHABET.length)] }
        .joinToString("")

private fun candidate(): BigInteger = System.currentTimeMillis().toBigInteger().shiftLeft(RANDOM_BITS) + BigInteger(RANDOM_BITS, random)
