package com.kakao.actionbase.hbase

import com.kakao.actionbase.test.StorageContract
import org.apache.hadoop.hbase.TableName
import org.apache.hadoop.hbase.io.compress.Compression
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

val options =
    mapOf(
        "hbase.zookeeper.quorum" to (System.getenv("HBASE_ZOOKEEPER_QUORUM") ?: "localhost"),
        "compression" to "GZ",
    )

class HBaseStorageTest : StorageContract(HBaseStorageProvider().open(options)) {
    @Test
    fun `이미 있는 테이블은 새로 만들 수 없는 설정이어도 그대로 쓴다`() {
        val name = "contract.kept${System.nanoTime()}"

        HBaseStorage(options).use { it.create(name).block() }
        HBaseStorage(options + ("compression" to "LZ4")).use { it.create(name).block() }

        assertEquals(Compression.Algorithm.GZ, compressionOf(name))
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
