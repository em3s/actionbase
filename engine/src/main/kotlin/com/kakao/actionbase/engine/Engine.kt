package com.kakao.actionbase.engine

import com.kakao.actionbase.engine.control.Definitions
import com.kakao.actionbase.engine.data.Mutations
import com.kakao.actionbase.engine.data.Queries
import com.kakao.actionbase.engine.data.Queues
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
    private val async: Log = wal,
    val tenant: String = "actionbase",
    refreshEvery: Duration = Duration.ofMinutes(1),
) : AutoCloseable {
    init {
        require(TENANT.matches(tenant)) { "'$tenant' is not a valid tenant. Use letters, 0-9 and _" }
        storage.create("$tenant.system").block()
    }

    private val system = storage.table("$tenant.system")
    private val locks = Locks()

    val defaultStorage = "$tenant.data"
    val catalog = Catalog(system).also { it.refresh().block() }
    val definitions = Definitions(catalog, system, storage, locks)
    val queries = Queries(catalog, storage)
    val mutations = Mutations(tenant, catalog, storage, queries, locks, wal, cdc, async)
    val queues = Queues(catalog, mutations, queries)

    private val refreshing: Disposable =
        Flux
            .interval(refreshEvery)
            .onBackpressureDrop()
            .concatMap { catalog.refreshOrKeep() }
            .subscribe()

    override fun close() {
        refreshing.dispose()
        listOf(wal, cdc, async, storage).distinct().forEach(AutoCloseable::close)
    }

    private companion object {
        val TENANT = Regex("[A-Za-z0-9_]+")
    }
}
