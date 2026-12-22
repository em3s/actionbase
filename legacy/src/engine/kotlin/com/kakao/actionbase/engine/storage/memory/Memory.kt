package com.kakao.actionbase.engine.storage.memory

import com.kakao.actionbase.engine.datastore.impl.ByteArrayStore
import com.kakao.actionbase.engine.storage.DatastoreUri
import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.engine.storage.StorageTable
import reactor.core.publisher.Mono

class MemoryStorageTable(
    store: ByteArrayStore,
) : StorageTable(store.table)

class MemoryStorageBackend : AutoCloseable {
    private val storage = MemoryStorage()
    val defaultNamespace = "default"

    fun getStorageTable(
        namespace: String,
        name: String,
    ): Mono<StorageTable> = Mono.just(StorageTable(storage.table("$namespace.$name")))

    fun getStorageTable(uri: String): Mono<StorageTable> =
        DatastoreUri.parse(uri).let { (namespace, name) -> getStorageTable(namespace.ifEmpty { defaultNamespace }, name) }

    override fun close() = storage.close()
}
