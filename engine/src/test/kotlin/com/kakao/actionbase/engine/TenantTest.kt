package com.kakao.actionbase.engine

import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import org.junit.jupiter.api.Assertions.assertEquals

class TenantTest {
    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
- name: the same collection of two tenants in one storage does not mix
  given: [kakao, daum]
  when: {op: insert, edge: {version: 1, source: alice, target: phone}}
  then: {kakao: 1, daum: 0}
""",
    )
    fun `a tenant sees only its own data`(
        given: List<String>,
        `when`: Operation,
        then: Map<String, Long>,
    ) {
        val storage = MemoryStorage()
        val engines = given.map { Engine(storage, tenant = it).also(::createLikes) }

        engines
            .first()
            .mutations
            .write("shop", "likes", listOf(`when`), Origin("alice", "r-1"))
            .block()

        assertEquals(then, engines.associate { it.tenant to it.countLikes("alice") })
    }

    private fun createLikes(engine: Engine) {
        val likes = Collection("shop", "likes", Schema.Edge(Field(Type.STRING), Field(Type.STRING)), engine.defaultStorage)
        listOf(Database("shop"), likes).forEach { engine.definitions.create(it, "alice").block() }
    }

    private fun Engine.countLikes(source: String): Long =
        queries
            .counts("shop", "likes", listOf(source), Direction.OUT)
            .block()!!
            .single()
            .count
}
