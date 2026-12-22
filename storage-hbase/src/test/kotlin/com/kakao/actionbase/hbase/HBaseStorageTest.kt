package com.kakao.actionbase.hbase

import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.test.StorageContract
import org.apache.hadoop.hbase.TableName
import org.apache.hadoop.hbase.io.compress.Compression
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

val options =
    mapOf(
        "hbase.zookeeper.quorum" to (System.getenv("HBASE_ZOOKEEPER_QUORUM") ?: "127.0.0.1"),
        "compression" to "GZ",
    )

class HBaseStorageTest : StorageContract(HBaseStorageProvider().open(options)) {
    @Test
    fun `an existing table is used as it is`() {
        val name = "contract.kept${System.nanoTime()}"

        HBaseStorage(options).use { it.create(name).block() }
        HBaseStorage(options + ("compression" to "LZ4")).use { it.create(name).block() }

        assertEquals(Compression.Algorithm.GZ, compressionOf(name))
    }

    @Test
    fun `a write fails when any part of its batch fails`() {
        val name = "contract.batch${System.nanoTime()}"
        val key = "likes".toByteArray()

        HBaseStorage(options).use { storage ->
            storage.create(name).block()
            storage.table(name).write(listOf(Write.Put(key, "text".toByteArray()))).block()

            assertThrows<Exception> {
                storage.table(name).write(listOf(Write.Put("phone".toByteArray(), key), Write.Increment(key, 1))).block()
            }
        }
    }

    private fun compressionOf(name: String): Compression.Algorithm =
        connect(options).use {
            it.admin
                .getDescriptor(TableName.valueOf(name.replace('.', ':')))
                .join()
                .columnFamilies
                .single()
                .compressionType
        }

    companion object {
        @JvmStatic
        @AfterAll
        fun drop() =
            connect(options).use { connection ->
                connection.admin
                    .listTableNamesByNamespace("contract")
                    .join()
                    .forEach { name ->
                        connection.admin
                            .disableTable(name)
                            .thenCompose { connection.admin.deleteTable(name) }
                            .join()
                    }
            }
    }
}
