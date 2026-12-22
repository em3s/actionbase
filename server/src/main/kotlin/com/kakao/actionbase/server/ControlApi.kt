package com.kakao.actionbase.server

import com.kakao.actionbase.engine.Alias
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.Definition
import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.Queue
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.json
import org.springframework.http.HttpStatus.CREATED
import org.springframework.http.HttpStatus.NO_CONTENT
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import reactor.core.publisher.Mono
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.node.StringNode

@ControlPlane
@RequestMapping("/v4/databases")
class DatabaseApi(
    engine: Engine,
) {
    private val definitions = engine.definitions

    @GetMapping
    fun list(): Mono<Map<String, List<JsonNode>>> =
        definitions.list(Database::class.java).map { found ->
            mapOf("databases" to found.map(::view))
        }

    @PostMapping
    @ResponseStatus(CREATED)
    fun create(
        @RequestBody body: ObjectNode,
        origin: Origin,
    ): Mono<JsonNode> = definitions.create(body.read(Database::class.java), origin.actor).map(::view)

    @GetMapping("/{database}")
    fun get(
        @PathVariable database: String,
    ): Mono<JsonNode> = definitions.get(Database::class.java, database).map(::view)

    @PutMapping("/{database}")
    fun update(
        @PathVariable database: String,
        @RequestBody body: ObjectNode,
        origin: Origin,
    ): Mono<JsonNode> = definitions.update(Database::class.java, body, origin.actor, database).map(::view)

    @DeleteMapping("/{database}")
    @ResponseStatus(NO_CONTENT)
    fun delete(
        @PathVariable database: String,
    ): Mono<Void> = definitions.delete(Database::class.java, database)
}

@ControlPlane
@RequestMapping("/v4/databases/{database}/{kind:collections|aliases|queues}")
class DefinitionApi(
    private val engine: Engine,
) {
    private val definitions = engine.definitions

    @GetMapping
    fun list(
        @PathVariable database: String,
        @PathVariable kind: String,
    ): Mono<Map<String, List<JsonNode>>> = definitions.list(type(kind), database).map { found -> mapOf(kind to found.map(::view)) }

    @PostMapping
    @ResponseStatus(CREATED)
    fun create(
        @PathVariable database: String,
        @PathVariable kind: String,
        @RequestBody body: ObjectNode,
        origin: Origin,
    ): Mono<JsonNode> {
        if (kind != "aliases") body.putIfAbsent("storage", StringNode(engine.defaultStorage))
        return definitions.create(body.put("database", database).read(type(kind)), origin.actor).map(::view)
    }

    @GetMapping("/{name}")
    fun get(
        @PathVariable database: String,
        @PathVariable kind: String,
        @PathVariable name: String,
    ): Mono<JsonNode> = definitions.get(type(kind), database, name).map(::view)

    @PutMapping("/{name}")
    fun update(
        @PathVariable database: String,
        @PathVariable kind: String,
        @PathVariable name: String,
        @RequestBody body: ObjectNode,
        origin: Origin,
    ): Mono<JsonNode> = definitions.update(type(kind), body, origin.actor, database, name).map(::view)

    @DeleteMapping("/{name}")
    @ResponseStatus(NO_CONTENT)
    fun delete(
        @PathVariable database: String,
        @PathVariable kind: String,
        @PathVariable name: String,
    ): Mono<Void> = definitions.delete(type(kind), database, name)
}

private fun type(kind: String): Class<out Definition> =
    when (kind) {
        "collections" -> Collection::class.java
        "aliases" -> Alias::class.java
        else -> Queue::class.java
    }

private fun <T : Definition> ObjectNode.read(type: Class<T>): T =
    require(!has("kind") && !has("audit")) { "kind and audit are set by the server" }.let {
        json.treeToValue(put("kind", type.simpleName.lowercase()) as JsonNode, type)
    }

private fun view(definition: Definition): JsonNode = json.valueToTree<ObjectNode>(definition).apply { remove("kind") }
