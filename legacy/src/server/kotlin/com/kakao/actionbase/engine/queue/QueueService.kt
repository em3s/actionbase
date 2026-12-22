package com.kakao.actionbase.engine.queue

import com.kakao.actionbase.codec.hash
import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.data.NewMessage
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.json
import reactor.core.publisher.Mono

class QueueService(
    private val engine: Engine,
) {
    fun enqueue(
        namespace: String,
        queue: String,
        request: EnqueueRequest,
    ): Mono<EnqueueResponse> =
        engine.queues
            .send(namespace, queue, request.messages.map { NewMessage(it.key, it.seq, json.valueToTree(it.value)) }, Origin("legacy", "legacy"))
            .map { sent -> sent.map { EnqueueResult(it.partition, it.id, it.status.name) } }
            .map { results -> EnqueueResponse(results.count { it.status == "CREATED" }, results) }
}

/** The formula v4 uses inside Queues, on the v4 hash. */
object PartitionHasher {
    fun partition(
        key: String,
        numPartitions: Int,
    ): Int {
        require(numPartitions > 0) { "numPartitions must be positive, got $numPartitions" }
        return Math.floorMod(hash(key), numPartitions)
    }
}
