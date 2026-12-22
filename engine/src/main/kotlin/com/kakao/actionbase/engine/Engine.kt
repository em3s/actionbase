package com.kakao.actionbase.engine

import com.kakao.actionbase.engine.control.Definitions
import com.kakao.actionbase.engine.data.Mutations
import com.kakao.actionbase.engine.data.Queries
import com.kakao.actionbase.engine.data.Queues
import com.kakao.actionbase.engine.data.Tables
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.NoLog
import com.kakao.actionbase.engine.storage.Locks
import com.kakao.actionbase.engine.storage.Storage
import reactor.core.Disposable
import reactor.core.publisher.Flux
import java.time.Duration

class Engine(
    private val storage: Storage,
    private val wal: Log = NoLog,
    private val cdc: Log = NoLog,
    private val defaultTable: String = "actionbase.data",
    private val systemTable: String = "actionbase.system",
    refreshEvery: Duration = Duration.ofSeconds(10),
) : AutoCloseable {
    private val system = storage.create(systemTable).block().let { storage.table(systemTable) }
    private val locks = Locks()
    private val tables = Tables(storage, defaultTable)

    val catalog = Catalog(system).also { it.refresh().block() }
    val definitions = Definitions(catalog, system, storage, locks, defaultTable)
    val queries = Queries(catalog, tables)
    val mutations = Mutations(catalog, tables, queries, locks, wal, cdc)
    val queues = Queues(catalog, mutations, queries)

    private val refreshing: Disposable =
        Flux
            .interval(refreshEvery)
            .onBackpressureDrop()
            .concatMap { catalog.refreshOrKeep() }
            .subscribe()

    override fun close() {
        refreshing.dispose()
        listOf(wal, cdc, storage).forEach(AutoCloseable::close)
    }
}
