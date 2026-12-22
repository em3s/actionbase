package com.kakao.actionbase.hbase

import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Record
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HBaseLogTest {
    @Test
    fun `records of one key are read in the order they were appended`() {
        val name = "contract.log${System.nanoTime()}"
        val versions = (1L..500L).toList()

        HBaseLogProvider().open(options + ("table" to name)).use { log ->
            versions.chunked(5).forEach {
                log
                    .append(
                        it.flatMap { version ->
                            listOf(like("alice", version), like("bob", version))
                        },
                    ).block()
            }
        }

        assertEquals(mapOf("alice" to versions, "bob" to versions), read(name))
    }

    private fun read(name: String): Map<String, List<Long>> =
        HBaseStorage(options).use { storage ->
            storage
                .table(name)
                .scan(byteArrayOf(), byteArrayOf(), Int.MAX_VALUE)
                .block()!!
                .map { json.readTree(it.value)["operation"]["edge"] }
                .groupBy({ it["source"].stringValue() }, { it["version"].longValue() })
        }

    private fun like(
        source: String,
        version: Long,
    ): Record =
        Record(
            id = "$version",
            time = version,
            tenant = "actionbase",
            database = "shop",
            collection = "likes",
            kind = "edge",
            operation = Operation(Op.INSERT, Edge(version, source = source, target = "phone")),
            mode = Mode.SYNC,
            actor = "alice",
            requestId = "$version",
            key = "$source:phone",
        )
}
