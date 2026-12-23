package com.kakao.actionbase.server

import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.data.Count
import com.kakao.actionbase.engine.data.Edges
import com.kakao.actionbase.engine.data.Messages
import com.kakao.actionbase.engine.data.NewMessage
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.data.Result
import com.kakao.actionbase.engine.data.Sent
import com.kakao.actionbase.engine.data.Vertices
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import reactor.core.publisher.Mono

data class Operations(
    val operations: List<Operation>,
)

data class Results(
    val results: List<Result>,
)

data class Find(
    val ids: List<Any>,
    val filter: String? = null,
)

data class Counts(
    val counts: List<Count>,
)

data class Deleted(
    val deleted: Int,
)

data class Send(
    val messages: List<NewMessage>,
)

data class SendResults(
    val results: List<Sent>,
)

@DataPlane
@RequestMapping("/v4/databases/{database}/collections/{collection}")
class CollectionApi(
    engine: Engine,
) {
    private val mutations = engine.mutations
    private val queries = engine.queries

    @PostMapping("/edges", "/vertices")
    fun write(
        @PathVariable database: String,
        @PathVariable collection: String,
        @RequestParam mode: String?,
        @RequestParam(defaultValue = "true") lock: Boolean,
        @RequestBody body: Operations,
        origin: Origin,
    ): Mono<Results> = mutations.write(database, collection, body.operations, origin, mode?.let(::mode), lock).map(::Results)

    @GetMapping("/edges")
    fun edges(
        @PathVariable database: String,
        @PathVariable collection: String,
        @RequestParam source: List<String>?,
        @RequestParam target: List<String>?,
        @RequestParam ids: List<String>?,
        @RequestParam filter: String?,
    ): Mono<Edges> =
        when {
            ids != null && source == null && target == null -> queries.edges(database, collection, ids, filter)
            ids == null && source != null && target != null -> queries.edges(database, collection, source, target, filter)
            else -> throw IllegalArgumentException("Give either source and target, or ids")
        }

    @PostMapping("/edges/find")
    fun find(
        @PathVariable database: String,
        @PathVariable collection: String,
        @RequestBody body: Find,
    ): Mono<Edges> = queries.edges(database, collection, body.ids, body.filter)

    @GetMapping("/vertices")
    fun vertices(
        @PathVariable database: String,
        @PathVariable collection: String,
        @RequestParam ids: List<String>,
        @RequestParam filter: String?,
    ): Mono<Vertices> = queries.vertices(database, collection, ids, filter)

    @GetMapping("/edges/count")
    fun count(
        @PathVariable database: String,
        @PathVariable collection: String,
        @RequestParam source: List<String>?,
        @RequestParam target: List<String>?,
    ): Mono<Counts> =
        start(source, target).let { (direction, nodes) ->
            queries.counts(database, collection, nodes, direction).map(::Counts)
        }

    @GetMapping("/indexes/{index}/edges")
    fun scan(
        @PathVariable database: String,
        @PathVariable collection: String,
        @PathVariable index: String,
        @RequestParam source: String?,
        @RequestParam target: String?,
        @RequestParam range: String?,
        @RequestParam filter: String?,
        @RequestParam cursor: String?,
        @RequestParam(defaultValue = "25") limit: Int,
    ): Mono<Edges> =
        start(source, target).let { (direction, node) ->
            queries.scan(database, collection, index, node, direction, range, filter, cursor, limit)
        }

    @DeleteMapping("/indexes/{index}/edges")
    fun deleteRange(
        @PathVariable database: String,
        @PathVariable collection: String,
        @PathVariable index: String,
        @RequestParam source: String?,
        @RequestParam target: String?,
        @RequestParam range: String?,
        @RequestParam(defaultValue = "25") limit: Int,
        @RequestParam query: MultiValueMap<String, String>,
        origin: Origin,
    ): Mono<Deleted> {
        require("filter" !in query) { "A range delete does not take a filter" }
        val unknown = query.keys - setOf("source", "target", "range", "limit")
        require(unknown.isEmpty()) { "A range delete does not take '${unknown.first()}'" }
        return start(source, target).let { (direction, node) ->
            mutations.deleteRange(database, collection, index, node, direction, range, limit, origin).map(::Deleted)
        }
    }

    private fun <T : Any> start(
        source: T?,
        target: T?,
    ): Pair<Direction, T> =
        require((source == null) != (target == null)) { "Give either source or target" }.let {
            if (source != null) Direction.OUT to source else Direction.IN to target!!
        }

    private fun mode(name: String): Mode =
        requireNotNull(Mode.entries.find { it.name.lowercase() == name }) { "mode must be sync or async, got '$name'" }
}

@DataPlane
@RequestMapping("/v4/databases/{database}/queues/{queue}")
class QueueApi(
    engine: Engine,
) {
    private val queues = engine.queues

    @PostMapping("/messages")
    fun send(
        @PathVariable database: String,
        @PathVariable queue: String,
        @RequestBody body: Send,
        origin: Origin,
    ): Mono<SendResults> = queues.send(database, queue, body.messages, origin).map(::SendResults)

    @GetMapping("/partitions/{partition}/messages")
    fun poll(
        @PathVariable database: String,
        @PathVariable queue: String,
        @PathVariable partition: Int,
        @RequestParam after: Long?,
        @RequestParam until: Long?,
        @RequestParam(defaultValue = "25") limit: Int,
    ): Mono<Messages> = queues.poll(database, queue, partition, after, until, limit)

    @DeleteMapping("/partitions/{partition}/messages")
    fun commit(
        @PathVariable database: String,
        @PathVariable queue: String,
        @PathVariable partition: Int,
        @RequestParam until: Long,
        origin: Origin,
    ): Mono<Deleted> = queues.commit(database, queue, partition, until, origin).map(::Deleted)
}
