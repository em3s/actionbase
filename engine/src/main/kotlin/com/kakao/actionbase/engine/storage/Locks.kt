package com.kakao.actionbase.engine.storage

import com.kakao.actionbase.codec.timeOf
import com.kakao.actionbase.codec.timestamp
import com.kakao.actionbase.engine.Unavailable
import reactor.core.publisher.Mono
import java.time.Duration

class Locks(
    private val expiry: Duration = Duration.ofSeconds(60),
    private val patience: Duration = Duration.ofSeconds(5),
) {
    fun <T : Any> hold(
        table: Table,
        key: ByteArray,
        action: () -> Mono<T>,
    ): Mono<T> = Mono.usingWhen(acquire(table, key), { action() }, { table.deleteIfEquals(key, it) })

    private fun acquire(
        table: Table,
        key: ByteArray,
    ): Mono<ByteArray> =
        attempt(table, key)
            .switchIfEmpty(clearExpired(table, key))
            .repeatWhenEmpty { it.take(patience.dividedBy(RETRY)).delayElements(RETRY) }
            .switchIfEmpty(Mono.error { Unavailable("Another write is holding the lock, try again") })

    private fun attempt(
        table: Table,
        key: ByteArray,
    ): Mono<ByteArray> =
        Mono.defer {
            timestamp(System.currentTimeMillis()).let { token -> table.putIfAbsent(key, token).filter { it }.map { token } }
        }

    private fun clearExpired(
        table: Table,
        key: ByteArray,
    ): Mono<ByteArray> =
        table
            .get(listOf(key))
            .filter { it.isNotEmpty() && System.currentTimeMillis() - timeOf(it.first().value) > expiry.toMillis() }
            .flatMap { table.deleteIfEquals(key, it.first().value) }
            .then(Mono.empty())
}

private val RETRY = Duration.ofMillis(50)
