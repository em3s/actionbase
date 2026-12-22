package com.kakao.actionbase.engine

import com.kakao.actionbase.engine.data.NewMessage
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.log.Status
import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import org.junit.jupiter.api.Assertions.assertEquals
import reactor.core.publisher.Mono
import java.time.Duration

class CatalogTest {
    data class Case(
        val metadataReadable: Boolean,
    )

    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
- name: a queue made on another server works after a refresh
  given: {metadataReadable: true}
  when: [events, mails]
  then: {events: created, mails: created}

- name: a known queue keeps working while metadata cannot be read
  given: {metadataReadable: false}
  when: [events, mails]
  then: {events: created, mails: null}
""",
    )
    fun `a server works from its copy of the definitions`(
        given: Case,
        `when`: List<String>,
        then: Map<String, Status?>,
    ) {
        val storage = MemoryStorage()
        val control = Engine(storage)
        control.create(Database("shop"), Queue("shop", "events", storage = "actionbase.data"))

        val unstable = UnstableStorage(storage)
        val data = Engine(unstable, refreshEvery = Duration.ofMillis(20))
        unstable.readable = given.metadataReadable
        control.create(Queue("shop", "mails", storage = "actionbase.data"))
        Thread.sleep(300)

        assertEquals(then, `when`.associateWith { data.send(it) })
    }

    private fun Engine.create(vararg all: Definition) = all.forEach { definitions.create(it, "alice").block() }

    private fun Engine.send(queue: String): Status? =
        queues
            .send("shop", queue, listOf(NewMessage("alice", 1, json.valueToTree("hello"))), Origin("alice", "r-1"))
            .map { it.single().status }
            .onErrorResume(NotFound::class.java) { Mono.empty() }
            .block()

    private class UnstableStorage(
        private val storage: MemoryStorage,
    ) : Storage by storage {
        var readable = true

        override fun table(name: String): Table =
            if (name ==
                "actionbase.system"
            ) {
                UnstableTable(storage.table(name))
            } else {
                storage.table(name)
            }

        private inner class UnstableTable(
            private val table: Table,
        ) : Table by table {
            override fun scan(
                start: ByteArray,
                stop: ByteArray,
                limit: Int,
            ) = if (readable) table.scan(start, stop, limit) else Mono.error(Unavailable("metadata is down"))
        }
    }
}
