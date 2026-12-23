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
) {
    fun <T : Definition> list(
        type: Class<T>,
        database: String? = null,
    ): Mono<List<T>> =
        catalog
            .refresh()
            .then(Mono.fromCallable { database?.let { find(Database::class.java, it) } })
            .then(Mono.fromCallable { catalog.all(database).filterIsInstance(type) })

    fun <T : Definition> get(
        type: Class<T>,
        database: String,
        name: String? = null,
    ): Mono<T> = catalog.refresh().then(Mono.fromCallable { find(type, database, name) })

    fun <T : Definition> create(
        definition: T,
        actor: String,
    ): Mono<T> =
        exclusively {
            checkNew(definition)
            val now = System.currentTimeMillis()
            createTable(definition).then(save(definition, Audit(1, now, actor, now, actor)))
        }

    fun <T : Definition> update(
        type: Class<T>,
        patch: ObjectNode,
        actor: String,
        database: String,
        name: String? = null,
    ): Mono<T> =
        exclusively {
            val old = find(type, database, name)
            val new = patch(type, old, patch)
            old.checkReplaceable(new)
            checkReferences(new)
            save(new, old.audit!!.copy(revision = old.audit!!.revision + 1, updatedAt = System.currentTimeMillis(), updatedBy = actor))
        }

    fun <T : Definition> delete(
        type: Class<T>,
        database: String,
        name: String? = null,
    ): Mono<Void> =
        exclusively {
            val definition = find(type, database, name)
            checkRemovable(definition)
            table
                .write(listOf(Write.Delete(Catalog.rowKey(definition))))
                .then(catalog.refresh())
                .thenReturn(definition)
        }.then()

    private fun <R : Any> exclusively(action: () -> Mono<R>): Mono<R> =
        locks.hold(table, LOCK) { catalog.refresh().then(Mono.defer(action)) }

    private fun <T : Definition> find(
        type: Class<T>,
        database: String,
        name: String? = null,
    ): T {
        val definition = catalog.find(database, name)
        return if (type.isInstance(
                definition,
            )
        ) {
            type.cast(definition)
        } else {
            throw NotFound("${type.simpleName} '${path(database, name)}' does not exist")
        }
    }

    private fun <T : Definition> patch(
        type: Class<T>,
        old: T,
        patch: ObjectNode,
    ): T {
        val node = json.valueToTree<ObjectNode>(old)
        val changed = patch.propertyNames().filter { it in FIXED && patch[it] != node[it] }
        require(changed.isEmpty()) { "$changed cannot change" }
        val new = json.treeToValue(node.setAll(patch) as JsonNode, type)
        require(new.name == old.name) { "The name '${old.name}' cannot change" }
        return new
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
        storageOf(definition)?.let { require(TABLE.matches(it)) { "Storage looks like namespace.table, got '$it'" } }
    }

    private fun checkRemovable(definition: Definition) {
        val siblings = catalog.all(definition.database) - definition
        val aliases = siblings.filterIsInstance<Alias>().filter { it.collection == definition.name }.map { it.alias }
        when {
            definition !is Alias && definition.active -> throw Conflict("Deactivate it before deleting it")
            definition is Database && siblings.isNotEmpty() -> throw Conflict("Database '${definition.database}' is not empty")
            aliases.isNotEmpty() -> throw Conflict("Still used by alias $aliases")
        }
    }

    private fun createTable(definition: Definition): Mono<Void> = storageOf(definition)?.let { storage.create(it) } ?: Mono.empty()

    private fun storageOf(definition: Definition): String? =
        when (definition) {
            is Collection -> definition.storage
            is Queue -> definition.storage
            is Alias, is Database -> null
        }

    private fun <T : Definition> save(
        definition: T,
        audit: Audit,
    ): Mono<T> {
        @Suppress("UNCHECKED_CAST")
        val saved = definition.audited(audit) as T
        return table
            .write(listOf(Write.Put(Catalog.rowKey(saved), json.writeValueAsBytes(saved))))
            .then(catalog.refresh())
            .thenReturn(saved)
    }

    private fun path(
        database: String,
        name: String?,
    ): String = listOfNotNull(database, name).joinToString(".")

    private companion object {
        val LOCK = "lock".toByteArray()
        val FIXED = setOf("kind", "database", "queue", "audit")
        val NAME = Regex("[a-z][a-z0-9_]{0,63}")
        val TABLE = Regex("[A-Za-z0-9_]+\\.[A-Za-z0-9_][A-Za-z0-9_.-]*")
    }
}
