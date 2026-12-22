package com.kakao.actionbase.engine.util

import com.kakao.actionbase.engine.data.Mutations
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

private val v4 =
    Class
        .forName("${Mutations::class.java.name}Kt")
        .getDeclaredMethod("runEvenIfCancelled", Mono::class.java)
        .apply { isAccessible = true }

@Suppress("UNCHECKED_CAST")
fun <T : Any> Mono<T>.runEvenIfCancelled(): Mono<T> = v4.invoke(null, this) as Mono<T>

fun <T : Any> Flux<T>.runEvenIfCancelled(): Flux<T> = collectList().runEvenIfCancelled().flatMapIterable { it }
