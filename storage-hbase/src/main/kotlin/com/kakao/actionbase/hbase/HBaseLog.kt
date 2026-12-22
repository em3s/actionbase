package com.kakao.actionbase.hbase

import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.codec.hash
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.LogProvider
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.ulid
import reactor.core.publisher.Mono

class HBaseLogProvider : LogProvider {
    override val type = "hbase"

    override fun open(options: Map<String, String>): Log {
        val table = options.required("table")
        val storage = HBaseStorage(options)
        storage.create(table).block()
        return HBaseLog(storage, table)
    }
}

class HBaseLog(
    private val storage: Storage,
    table: String,
) : Log {
    private val table = storage.table(table)

    override fun append(records: List<Record>): Mono<Void> =
        Mono
            .fromCallable {
                records.map { record ->
                    val key = byteArrayOf(hash(record.key).toByte()) + ulid().toByteArray()
                    Write.Put(key, json.writeValueAsBytes(record))
                }
            }.flatMap(table::write)

    override fun close() = storage.close()
}
