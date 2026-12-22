package com.kakao.actionbase.server.api.graph.v3.metadata

import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.Definition
import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.Queue
import com.kakao.actionbase.engine.storage.MemoryStorage
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException

/** v4 checks a name when it creates the definition, so each check creates one in an empty engine. */
object V3NameValidator {
    fun validateDatabase(name: String): String = validate(name, Database(name))

    fun validateTable(name: String): String = validate(name, Queue("db", name, storage = "a.b"))

    fun validateAlias(name: String): String = validateTable(name)

    private fun validate(
        name: String,
        definition: Definition,
    ): String =
        Engine(MemoryStorage()).use { engine ->
            if (definition !is Database) engine.definitions.create(Database("db"), "legacy").block()
            runCatching { engine.definitions.create(definition, "legacy").block() }
                .getOrElse { throw ResponseStatusException(HttpStatus.BAD_REQUEST, it.message, it) }
            name
        }
}
