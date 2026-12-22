package com.kakao.actionbase.log.kafka

import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.LogProvider
import com.kakao.actionbase.engine.log.Record
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.serialization.StringSerializer
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import java.util.concurrent.CompletableFuture

class KafkaLogProvider : LogProvider {
    override val type = "kafka"

    override fun open(options: Map<String, String>): Log =
        KafkaLog(requireNotNull(options["topic"]) { "The kafka log needs a 'topic' option" }, options - "topic")
}

private class KafkaLog(
    private val topic: String,
    config: Map<String, String>,
) : Log {
    private val producer = KafkaProducer(config, StringSerializer(), StringSerializer())

    override fun append(records: List<Record>): Mono<Void> =
        Mono
            .fromCallable { records.map(::send) }
            .subscribeOn(Schedulers.boundedElastic())
            .flatMap { sent -> Mono.fromFuture(CompletableFuture.allOf(*sent.toTypedArray())) }
            .publishOn(Schedulers.parallel())

    override fun close() = producer.close()

    private fun send(record: Record): CompletableFuture<Unit> =
        CompletableFuture<Unit>().also { sent ->
            producer.send(ProducerRecord(topic, record.key, json.writeValueAsString(record))) { _, error ->
                if (error == null) sent.complete(Unit) else sent.completeExceptionally(error)
            }
        }
}
