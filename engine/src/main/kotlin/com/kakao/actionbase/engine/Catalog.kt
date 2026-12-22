package com.kakao.actionbase.engine

import com.kakao.actionbase.engine.storage.Table
import org.slf4j.LoggerFactory
import reactor.core.publisher.Mono
import java.util.concurrent.atomic.AtomicLong

class Catalog(
    private val table: Table,
) {
    private val reads = AtomicLong()
    private var snapshot = Snapshot(0, emptyMap())

    fun refresh(): Mono<Void> =
        Mono.defer {
            reads.incrementAndGet().let { read ->
                table
                    .scan(PREFIX, END, Int.MAX_VALUE)
                    .map { rows -> rows.map { json.readValue(it.value, Definition::class.java) }.associateBy { key(it.database, it.name) } }
                    .doOnNext { replace(Snapshot(read, it)) }
                    .then()
            }
        }

    fun refreshOrKeep(): Mono<Void> =
        refresh().onErrorResume {
            log.warn("Metadata could not be read, serving the last copy: {}", it.toString())
            Mono.empty()
        }

    fun all(database: String? = null): List<Definition> = current().values.filter { database == null || it.database == database }

    fun find(
        database: String,
        name: String? = null,
    ): Definition? = current()[key(database, name)]

    fun collection(
        database: String,
        name: String,
    ): Collection =
        when (val found = active(database, name)) {
            is Alias -> collection(database, found.collection)
            is Collection -> found
            is Queue -> found.messages
            is Database -> throw NotFound("Collection '$database.$name' does not exist")
        }

    fun queue(
        database: String,
        name: String,
    ): Queue = active(database, name) as? Queue ?: throw NotFound("Queue '$database.$name' does not exist")

    private fun active(
        database: String,
        name: String,
    ): Definition =
        listOf(find(database), find(database, name))
            .map { it ?: throw NotFound("'$database.$name' does not exist") }
            .onEach { if (!it.active) throw Conflict("'${listOfNotNull(it.database, it.name).joinToString(".")}' is inactive") }
            .last()

    @Synchronized
    private fun current(): Map<String, Definition> = snapshot.definitions

    @Synchronized
    private fun replace(next: Snapshot) {
        if (next.read > snapshot.read) snapshot = next
    }

    private class Snapshot(
        val read: Long,
        val definitions: Map<String, Definition>,
    )

    companion object {
        private val log = LoggerFactory.getLogger(Catalog::class.java)
        private val PREFIX = "definition/".toByteArray()
        private val END = "definition0".toByteArray()

        fun key(
            database: String,
            name: String? = null,
        ): String = listOfNotNull(database, name).joinToString("/")

        fun rowKey(definition: Definition): ByteArray = PREFIX + key(definition.database, definition.name).toByteArray()
    }
}
