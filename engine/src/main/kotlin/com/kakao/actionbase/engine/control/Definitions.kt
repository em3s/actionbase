package com.kakao.actionbase.engine.control

import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.Alias
import com.kakao.actionbase.engine.Audit
import com.kakao.actionbase.engine.Catalog
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Conflict
import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.Definition
import com.kakao.actionbase.engine.NotFound
import com.kakao.actionbase.engine.Queue
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.kind
import com.kakao.actionbase.engine.storage.Locks
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.Table
import reactor.core.publisher.Mono
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

class Definitions(
    private val catalog: Catalog,
    private val table: Table,
    private val storage: Storage,
    private val locks: Locks,
    private val defaultTable: String,
) {
    fun <T : Definition> list(
        type: Class<T>,
        database: String? = null,
    ): Mono<List<T>> =
        catalog.refresh().then(
            Mono.fromCallable {
                if (database != null) found(Database::class.java, database, null)
                catalog.all(database).filterIsInstance(type)
            },
        )

    fun <T : Definition> get(
        type: Class<T>,
        database: String,
        name: String? = null,
    ): Mono<T> = catalog.refresh().then(Mono.fromCallable { found(type, database, name) })

    fun <T : Definition> create(
        definition: T,
        actor: String,
    ): Mono<T> =
        exclusively {
            checkNew(definition)
            storageOf(definition)
                .map(storage::create)
                .fold(Mono.empty<Void>()) { done, create -> done.then(create) }
                .then(save(definition, now().let { Audit(1, it, actor, it, actor) }))
        }

    fun <T : Definition> update(
        type: Class<T>,
        patch: ObjectNode,
        actor: String,
        database: String,
        name: String? = null,
    ): Mono<T> =
        exclusively {
            found(type, database, name).let { old ->
                old.patched(type, patch).let { next ->
                    old.checkReplaceable(next)
                    checkReferences(next)
                    save(next, old.audit!!.run { copy(revision = revision + 1, updatedAt = now(), updatedBy = actor) })
                }
            }
        }

    fun <T : Definition> delete(
        type: Class<T>,
        database: String,
        name: String? = null,
    ): Mono<Void> =
        exclusively {
            found(type, database, name).let {
                checkRemovable(it)
                table.write(listOf(Write.Delete(Catalog.rowKey(it)))).then(catalog.refresh()).thenReturn(it)
            }
        }.then()

    private fun <R : Any> exclusively(action: () -> Mono<R>): Mono<R> =
        locks.hold(table, LOCK) { catalog.refresh().then(Mono.defer(action)) }

    private fun <T : Definition> found(
        type: Class<T>,
        database: String,
        name: String?,
    ): T =
        catalog.find(database, name)?.takeIf(type::isInstance)?.let(type::cast)
            ?: throw NotFound("${type.simpleName} '${listOfNotNull(database, name).joinToString(".")}' does not exist")

    private fun <T : Definition> T.patched(
        type: Class<T>,
        patch: ObjectNode,
    ): T =
        json.valueToTree<ObjectNode>(this).let { old ->
            patch.propertyNames().filter { it in FIXED && patch[it] != old[it] }.let { require(it.isEmpty()) { "$it cannot change" } }
            json.treeToValue(old.setAll(patch) as JsonNode, type)
        }

    private fun checkNew(definition: Definition) {
        listOfNotNull(definition.database, definition.name).forEach {
            require(NAME.matches(it)) { "'$it' is not a valid name. Use a-z, 0-9 and _, start with a letter, at most 64 characters" }
        }
        if (catalog.find(definition.database, definition.name) != null) {
            throw Conflict("'${Catalog.key(definition.database, definition.name)}' already exists")
        }
        if (definition !is Database && catalog.find(definition.database) == null) {
            throw NotFound("Database '${definition.database}' does not exist")
        }
        checkReferences(definition)
    }

    private fun checkReferences(definition: Definition) {
        if (definition is Alias) {
            require(catalog.find(definition.database, definition.collection) is Collection) {
                "Alias target '${definition.collection}' is not a collection of '${definition.database}'"
            }
        }
        if (definition is Collection) {
            require(storage.supports(definition.schema)) { "This storage does not support ${definition.schema.kind}" }
        }
        storageOf(definition).forEach { require(TABLE.matches(it)) { "Storage looks like namespace.table, got '$it'" } }
    }

    private fun checkRemovable(definition: Definition) {
        if (definition !is Alias && definition.active) throw Conflict("Deactivate it before deleting it")
        if (definition is Database &&
            catalog.all(definition.database).size > 1
        ) {
            throw Conflict("Database '${definition.database}' is not empty")
        }
        catalog.all(definition.database).filterIsInstance<Alias>().filter { it.collection == definition.name }.let { aliases ->
            if (aliases.isNotEmpty()) throw Conflict("Still used by alias ${aliases.map { it.alias }}")
        }
    }

    private fun storageOf(definition: Definition): List<String> =
        when (definition) {
            is Collection -> listOf(definition.storage ?: defaultTable)
            is Queue -> listOf(definition.storage ?: defaultTable)
            is Alias, is Database -> emptyList()
        }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Definition> save(
        definition: T,
        audit: Audit,
    ): Mono<T> =
        (definition.audited(audit) as T).let { saved ->
            table
                .write(listOf(Write.Put(Catalog.rowKey(saved), json.writeValueAsBytes(saved))))
                .then(catalog.refresh())
                .thenReturn(saved)
        }

    private fun now(): Long = System.currentTimeMillis()

    private companion object {
        val LOCK = "lock".toByteArray()
        val FIXED = setOf("kind", "database", "queue", "audit")
        val NAME = Regex("[a-z][a-z0-9_]{0,63}")
        val TABLE = Regex("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*")
    }
}
