package com.kakao.actionbase.engine

import java.security.SecureRandom

private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val TIME_LENGTH = 10
private const val RANDOM_LENGTH = 16
private val random = SecureRandom()

fun ulid(time: Long = System.currentTimeMillis()): String =
    (TIME_LENGTH - 1 downTo 0).joinToString("") { "${ALPHABET[(time ushr 5 * it).toInt() and 31]}" } +
        ByteArray(RANDOM_LENGTH).also(random::nextBytes).joinToString("") { "${ALPHABET[it.toInt() and 31]}" }
