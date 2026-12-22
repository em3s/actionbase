package com.kakao.actionbase.storage.slatedb

import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.countOf
import com.kakao.actionbase.engine.storage.openStorage
import com.kakao.actionbase.test.StorageContract
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SlateStorageTest : StorageContract(openStorage("slatedb", mapOf("url" to "memory:///"))) {
    @Test
    fun `닫았다 다시 열어도 개수는 남고 락은 사라진다`(
        @TempDir folder: Path,
    ) {
        val options = mapOf("url" to folder.toUri().toString())
        openStorage("slatedb", options).use { storage ->
            storage.table("likes").run {
                repeat(2) { write(listOf(Write.Increment(PHONE, 1))).block() }
                putIfAbsent(LOCK, ALICE).block()
            }
        }
        openStorage("slatedb", options).use { storage ->
            storage.table("likes").run {
                assertEquals(2, countOf(get(listOf(PHONE)).block()!!.single().value))
                assertEquals(true, putIfAbsent(LOCK, ALICE).block())
            }
        }
    }

    private companion object {
        val PHONE = "phone".toByteArray()
        val LOCK = "lock".toByteArray()
        val ALICE = "alice".toByteArray()
    }
}
