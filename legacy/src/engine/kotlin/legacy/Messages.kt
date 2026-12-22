package legacy

import com.fasterxml.jackson.databind.ObjectMapper
import com.kakao.actionbase.codec.Json
import com.kakao.actionbase.codec.Vertex
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.v2.core.edge.TraceEdge
import com.kakao.actionbase.v2.core.metadata.Active
import com.kakao.actionbase.v2.core.metadata.EdgeOperation
import com.kakao.actionbase.v2.core.metadata.MutationMode
import com.kakao.actionbase.v2.engine.audit.Audit
import com.kakao.actionbase.v2.engine.cdc.Cdc
import com.kakao.actionbase.v2.engine.cdc.CdcContext
import com.kakao.actionbase.v2.engine.cdc.CdcFactory
import com.kakao.actionbase.v2.engine.client.kafka.KafkaClientFactory
import com.kakao.actionbase.v2.engine.edge.HashEdge
import com.kakao.actionbase.v2.engine.entity.EntityName
import com.kakao.actionbase.v2.engine.label.EdgeOperationStatus
import com.kakao.actionbase.v2.engine.metadata.MutationModeContext
import com.kakao.actionbase.v2.engine.wal.Wal
import com.kakao.actionbase.v2.engine.wal.WalFactory
import com.kakao.actionbase.v2.engine.wal.WalLog
import reactor.core.publisher.Mono
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import com.kakao.actionbase.codec.Edge as V4Edge
import com.kakao.actionbase.v2.core.edge.Edge as V2Edge

private const val SEPARATOR = "\u0000"
private val mapper = ObjectMapper()

/** Travels through v4 as the request id, so that the shim finds the records of its own write. */
class Ticket(
    val requestId: String,
    val traceId: String = "",
    val quiet: Boolean = false,
) {
    val text = listOf(requestId, traceId, UUID.randomUUID(), quiet).joinToString(SEPARATOR)
}

private fun Record.ticket() = requestId.split(SEPARATOR)

class WalToV3(
    private val wal: () -> Wal,
) : Log {
    override fun append(records: List<Record>): Mono<Void> =
        Mono.`when`(
            records.filterNot { it.ticket()[3].toBoolean() }.map { record ->
                val mode = MutationMode.valueOf(record.mode.name)
                wal().write(WalLog(record.aliasName(), record.label(), record.edge(), record.op(), MutationModeContext.of(mode, null), Audit(record.actor), record.ticket()[0]))
            },
        )
}

class CdcToV3(
    private val cdc: () -> Cdc,
) : Log {
    private val byRequest = ConcurrentHashMap<String, List<CdcContext>>()

    fun take(ticket: Ticket): List<CdcContext> = byRequest.remove(ticket.text).orEmpty()

    override fun append(records: List<Record>): Mono<Void> {
        val contexts = records.map { it to it.toContext() }
        contexts.forEach { (record, context) -> byRequest.merge(record.requestId, listOf(context)) { a, b -> a + b } }
        return Mono.`when`(contexts.filterNot { (record, _) -> record.ticket()[3].toBoolean() }.map { (_, context) -> cdc().write(context) })
    }

    private fun Record.toContext(): CdcContext {
        val (old, new) = before.toHashEdge() to after.toHashEdge()
        return CdcContext(
            label = label(),
            edge = edge(),
            op = op(),
            status = EdgeOperationStatus.valueOf(status!!.name),
            before = old,
            after = new,
            acc = (if (new == null) 0L else 1L) - (if (old == null) 0L else 1L),
            alias = aliasName(),
            audit = Audit(actor),
            requestId = ticket()[0],
        )
    }
}

private fun Record.label() = EntityName(database, collection)

private fun Record.aliasName() = alias?.let { EntityName(database, it) }

private fun Record.op() = EdgeOperation.valueOf(operation.op.name)

private fun Record.edge(): TraceEdge {
    val edge = operation.edge ?: operation.vertex!!.let { V4Edge(it.version, source = it.id, target = "-", properties = it.properties) }
    val id = edge.id?.let { mapOf("_id" to it) }.orEmpty()
    return V2Edge(edge.version, edge.source ?: "0", edge.target ?: "0", edge.properties.toV3() + id).withTraceId(ticket()[1])
}

private fun Any?.toHashEdge(): HashEdge? =
    when (this) {
        is V4Edge -> HashEdge(Active.ACTIVE, version, source!!, target!!, properties.toV3().notNull())
        is Vertex -> HashEdge(Active.ACTIVE, version, id, "-", properties.toV3().notNull())
        else -> null
    }

@Suppress("UNCHECKED_CAST")
private fun Map<String, Any?>.notNull(): Map<String, Any> = this as Map<String, Any>

fun Map<String, Any?>.toV3(): Map<String, Any?> = mapValues { it.value.toV3Value() }

fun Any?.toV3Value(): Any? = if (this is Json) mapper.readTree(text) else this

object NoWal : WalFactory {
    override fun create(
        properties: List<Properties>,
        kafkaClientFactory: KafkaClientFactory,
    ) = object : Wal {
        override fun write(walLog: WalLog): Mono<Void> = Mono.empty()

        override fun writeHeartBeat(
            labelName: EntityName,
            hostName: String,
        ): Mono<Void> = Mono.empty()
    }
}

object NoCdc : CdcFactory {
    override fun create(
        properties: List<Properties>,
        kafkaClientFactory: KafkaClientFactory,
    ) = object : Cdc {
        override fun write(log: CdcContext): Mono<Void> = Mono.empty()

        override fun writeHeartBeat(
            labelName: EntityName,
            hostName: String,
        ): Mono<Void> = Mono.empty()
    }
}
