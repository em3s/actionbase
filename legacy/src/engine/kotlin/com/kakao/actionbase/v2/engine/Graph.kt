package com.kakao.actionbase.v2.engine

import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.engine.storage.StorageTable
import com.kakao.actionbase.v2.core.code.EdgeEncoderFactory
import com.kakao.actionbase.v2.core.edge.TraceEdge
import com.kakao.actionbase.v2.core.metadata.Direction
import com.kakao.actionbase.v2.core.metadata.EdgeOperation
import com.kakao.actionbase.v2.core.metadata.MutationMode
import com.kakao.actionbase.v2.engine.audit.Audit
import com.kakao.actionbase.v2.engine.cdc.Cdc
import com.kakao.actionbase.v2.engine.cdc.CdcContext
import com.kakao.actionbase.v2.engine.cdc.CdcFactory
import com.kakao.actionbase.v2.engine.client.kafka.KafkaClientFactory
import com.kakao.actionbase.v2.engine.client.kafka.impl.DefaultKafkaClientFactory
import com.kakao.actionbase.v2.engine.client.web.impl.DefaultWebClientFactory
import com.kakao.actionbase.v2.engine.edge.MutationResult
import com.kakao.actionbase.v2.engine.edge.MutationResultItem
import com.kakao.actionbase.v2.engine.entity.EntityName
import com.kakao.actionbase.v2.engine.label.DeleteEdgeRequest
import com.kakao.actionbase.v2.engine.label.EdgeOperationStatus
import com.kakao.actionbase.v2.engine.label.InsertEdgeRequest
import com.kakao.actionbase.v2.engine.label.Label
import com.kakao.actionbase.v2.engine.label.hbase.HBaseIndexedLabel
import com.kakao.actionbase.v2.engine.metadata.Metadata
import com.kakao.actionbase.v2.engine.service.ddl.AliasDdlService
import com.kakao.actionbase.v2.engine.service.ddl.LabelDdlService
import com.kakao.actionbase.v2.engine.service.ddl.ServiceDdlService
import com.kakao.actionbase.v2.engine.service.ddl.StorageDdlService
import com.kakao.actionbase.v2.engine.sql.DataFrame
import com.kakao.actionbase.v2.engine.sql.ScanFilter
import com.kakao.actionbase.v2.engine.sql.StatKey
import com.kakao.actionbase.v2.engine.sql.StatLong
import com.kakao.actionbase.v2.engine.sql.WherePredicate
import com.kakao.actionbase.v2.engine.storage.jdbc.MetadataTable
import com.kakao.actionbase.v2.engine.wal.Wal
import com.kakao.actionbase.v2.engine.wal.WalFactory
import com.kakao.actionbase.v2.engine.wal.WalLog
import legacy.CdcToV3
import legacy.Ticket
import legacy.WalToV3
import legacy.toV4
import org.jetbrains.exposed.sql.Database
import org.slf4j.LoggerFactory
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import com.kakao.actionbase.engine.Database as V4Database
import com.kakao.actionbase.engine.data.Origin

/** The v2 engine as a view on one v4 engine with in-memory storage. */
class Graph(
    val wal: Wal,
    val cdc: Cdc,
) : AutoCloseable {
    internal val storage = MemoryStorage()
    internal val records = CdcToV3 { cdc }
    internal val engine = Engine(storage, WalToV3 { wal }, records, tenant = "legacy")

    val serviceDdl = ServiceDdlService(engine.definitions)
    val labelDdl = LabelDdlService(this)
    val aliasDdl = AliasDdlService(engine.definitions)
    val storageDdl = StorageDdlService()

    val metastore: Database get() = throw UnsupportedOperationException("v4 has no metastore")
    val metadataTable: MetadataTable get() = throw UnsupportedOperationException("v4 has no metastore")
    val localStore: StorageTable get() = StorageTable(storage.table("legacy.system"))

    val datastore = Datastore()
    val edgeEncoderFactory = EdgeEncoderFactory()

    class Datastore {
        fun getTable(uri: String): Mono<Any> = Mono.error(UnsupportedOperationException("compat: no HBase table $uri"))
    }

    fun getLabel(name: EntityName): Label = HBaseIndexedLabel(this, engine.catalog.collection(name.service, name.nameNotNull))

    fun mutate(
        alias: EntityName,
        label: Label,
        edges: List<TraceEdge>,
        operation: EdgeOperation,
        audit: Audit = Audit.default,
        requestId: String = "",
        bulk: Boolean = false,
        mode: MutationMode? = null,
    ): Mono<MutationResult> =
        Flux
            .fromIterable(edges)
            .concatMap { edge ->
                val ticket = Ticket(requestId, edge.traceId)
                if ((mode ?: label.entity.mode) == MutationMode.SYNC) {
                    label
                        .write(edge, operation, alias, ticket, audit.actor)
                        .map { MutationResultItem(it.status, edge.traceId, it.after ?: it.before) }
                } else {
                    engine.mutations
                        .write(alias.service, alias.nameNotNull, listOf(label.run { edge.toOperation(operation) }), Origin(audit.actor, ticket.text), mode?.toV4())
                        .map { MutationResultItem(EdgeOperationStatus.valueOf(it.single().status.name), edge.traceId, null) }
                }.onErrorResume {
                    log.warn("{} {}", operation, edge, it)
                    Mono.just(MutationResultItem(EdgeOperationStatus.ERROR, edge.traceId, null))
                }
            }.collectList()
            .map(::MutationResult)

    fun upsert(
        request: InsertEdgeRequest,
        bulk: Boolean = false,
        mode: MutationMode? = null,
    ) = mutate(request.name, getLabel(request.name), request.edges.map { it.toTraceEdge() }, EdgeOperation.INSERT, request.audit, request.requestId, bulk, mode)

    fun update(
        request: InsertEdgeRequest,
        bulk: Boolean = false,
        mode: MutationMode? = null,
    ) = mutate(request.name, getLabel(request.name), request.edges.map { it.toTraceEdge() }, EdgeOperation.UPDATE, request.audit, request.requestId, bulk, mode)

    fun delete(
        request: DeleteEdgeRequest,
        bulk: Boolean = false,
        mode: MutationMode? = null,
    ) = mutate(request.name, getLabel(request.name), request.edges.map { it.toTraceEdge() }, EdgeOperation.DELETE, request.audit, request.requestId, bulk, mode)

    fun singleStepQuery(
        scanFilter: ScanFilter,
        stats: Set<StatKey> = emptySet(),
    ): Mono<DataFrame> {
        val label = getLabel(scanFilter.name)
        val targets = scanFilter.tgt
        val found =
            when {
                scanFilter.selfEdge -> label.getSelf(scanFilter.srcSet.toList(), stats)
                targets != null -> label.get(scanFilter.srcSet.single(), targets.toList(), scanFilter.dir, stats)
                scanFilter.selectFields == listOf(COUNT) -> label.count(scanFilter.srcSet, scanFilter.dir)
                else -> label.scan(scanFilter, stats)
            }
        val degree =
            if (StatKey.SRC_DEGREE in stats) {
                label.count(scanFilter.srcSet.single(), scanFilter.dir).map { listOf(StatLong(StatKey.SRC_DEGREE, it.toRowWithSchema().single().getLong(COUNT))) }
            } else {
                Mono.just(emptyList())
            }
        return found
            .zipWith(degree) { rows, degrees -> rows.select(if (COUNT in scanFilter.selectFields) listOf("*") else scanFilter.selectFields).copy(stats = degrees) }
    }

    fun queryGet(
        name: EntityName,
        src: Any,
        tgt: Any,
        stats: Set<StatKey> = emptySet(),
    ): Mono<DataFrame> = singleStepQuery(ScanFilter(name = name, srcSet = setOf(src), tgt = setOf(tgt)), stats)

    fun queryScan(
        name: EntityName,
        start: Any,
        direction: Direction = ScanFilter.defaultDir,
        indexName: String? = null,
        stats: Set<StatKey> = emptySet(),
        otherPredicates: Set<WherePredicate> = emptySet(),
        limit: Int = ScanFilter.defaultLimit,
    ): Mono<DataFrame> =
        singleStepQuery(ScanFilter(name = name, srcSet = setOf(start), dir = direction, indexName = indexName, otherPredicates = otherPredicates, limit = limit), stats)

    fun updateAllMetadata(): Mono<Void> = engine.catalog.refresh()

    fun updateLabels(): Mono<Void> = engine.catalog.refresh()

    fun updateStorages(): Mono<Void> = engine.catalog.refresh()

    fun updateServices(): Mono<Void> = engine.catalog.refresh()

    fun updateAliases(): Mono<Void> = engine.catalog.refresh()

    override fun close() = engine.close()

    companion object {
        private const val COUNT = "COUNT(1)"
        private val log = LoggerFactory.getLogger(Graph::class.java)

        fun create(
            config: GraphConfig,
            walFactory: WalFactory,
            cdcFactory: CdcFactory,
            kafka: KafkaClientFactory = DefaultKafkaClientFactory,
            @Suppress("UNUSED_PARAMETER") web: DefaultWebClientFactory = DefaultWebClientFactory,
        ): Graph {
            if (config.systemMutationMode != null || config.readOnly) throw UnsupportedOperationException("v4 has no server-wide mutation mode and no read-only mode")
            WalLog.initialize(config.phase, config.tenant)
            CdcContext.initialize(config.phase, config.tenant)
            return Graph(walFactory.create(config.walProperties, kafka), cdcFactory.create(config.cdcProperties, kafka))
                .also { it.engine.definitions.create(V4Database(Metadata.sysServiceName, "The service v3 always had"), "legacy").block() }
        }
    }
}
