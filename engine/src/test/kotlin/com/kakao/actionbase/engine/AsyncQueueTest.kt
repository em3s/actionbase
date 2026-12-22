package com.kakao.actionbase.engine

import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.engine.log.Status
import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import org.junit.jupiter.api.Assertions.assertEquals
import reactor.core.publisher.Mono

class AsyncQueueTest {
    data class Setup(
        val separate: Boolean,
    )

    data class Request(
        val mode: Mode,
        val operation: Operation,
    )

    data class Expected(
        val status: Status,
        val wal: Int,
        val async: Int,
    )

    private class MemoryLog : Log {
        val records = mutableListOf<Record>()

        override fun append(records: List<Record>): Mono<Void> = Mono.fromRunnable { this.records += records }
    }

    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
- name: without a queue of its own, an async write goes to the WAL
  given: {separate: false}
  when: {mode: async, operation: {op: insert, edge: {version: 1, source: alice, target: phone}}}
  then: {status: queued, wal: 1, async: 0}

- name: with a queue of its own, an async write goes only there
  given: {separate: true}
  when: {mode: async, operation: {op: insert, edge: {version: 1, source: alice, target: phone}}}
  then: {status: queued, wal: 0, async: 1}

- name: a sync write still goes only to the WAL
  given: {separate: true}
  when: {mode: sync, operation: {op: insert, edge: {version: 1, source: alice, target: phone}}}
  then: {status: created, wal: 1, async: 0}
""",
    )
    fun `an async write goes to the configured queue`(
        given: Setup,
        `when`: Request,
        then: Expected,
    ) {
        val wal = MemoryLog()
        val async = MemoryLog()
        val engine = Engine(MemoryStorage(), wal, async = if (given.separate) async else wal)
        val likes = Collection("shop", "likes", Schema.Edge(Field(Type.STRING), Field(Type.STRING)), "actionbase.data")
        listOf(Database("shop"), likes).forEach { engine.definitions.create(it, "alice").block() }

        val results =
            engine.mutations
                .write("shop", "likes", listOf(`when`.operation), Origin("alice", "r-1"), `when`.mode)
                .block()!!

        assertEquals(then, Expected(results.single().status, wal.records.size, async.records.size))
    }
}
