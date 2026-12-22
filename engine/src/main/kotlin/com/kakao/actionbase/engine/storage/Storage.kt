package com.kakao.actionbase.engine.storage

import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Write
import reactor.core.publisher.Mono
import java.util.ServiceLoader

interface Storage : AutoCloseable {
    val shared: Boolean get() = true

    fun supports(schema: Schema): Boolean = true

    fun create(table: String): Mono<Void> = Mono.empty()

    fun table(name: String): Table

    override fun close() = Unit
}

interface Table {
    fun get(keys: List<ByteArray>): Mono<List<Row>>

    fun scan(
        start: ByteArray,
        stop: ByteArray,
        limit: Int,
    ): Mono<List<Row>>

    fun write(writes: List<Write>): Mono<Void>

    fun putIfAbsent(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean>

    fun deleteIfEquals(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean>
}

interface StorageProvider {
    val type: String

    fun open(options: Map<String, String>): Storage
}

fun openStorage(
    type: String,
    options: Map<String, String>,
): Storage =
    ServiceLoader.load(StorageProvider::class.java).toList().let { providers ->
        requireNotNull(providers.find { it.type == type }) {
            "Storage '$type' is not available in this build. Available: ${providers.map { it.type }}"
        }.open(options)
    }
