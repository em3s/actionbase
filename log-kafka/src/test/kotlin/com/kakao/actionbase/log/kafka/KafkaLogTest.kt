package com.kakao.actionbase.log.kafka

import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.engine.log.openLog
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.StringDeserializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.time.Duration
import java.util.UUID

@EnabledIfSystemProperty(named = "kafka", matches = ".+", disabledReason = "needs a running Kafka, set -Dkafka=host:port")
class KafkaLogTest {
    data class Step(
        val op: Op,
        val target: String,
    )

    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
        - name: records of one edge keep their order
          given: [{op: insert, target: phone}, {op: insert, target: book}]
          when: [{op: delete, target: phone}, {op: insert, target: cup}, {op: insert, target: phone}]
          then: {"alice:phone": [insert, delete, insert], "alice:book": [insert], "alice:cup": [insert]}
        """,
    )
    fun `Kafka log`(
        given: List<Step>,
        `when`: List<Step>,
        then: Map<String, List<Op>>,
    ) {
        val topic = "log-${UUID.randomUUID()}"
        val records = (given + `when`).mapIndexed { version, step -> record(step, version.toLong()) }

        openLog("kafka", mapOf("topic" to topic, "bootstrap.servers" to server)).use { log ->
            log.append(records.take(given.size)).block()
            log.append(records.drop(given.size)).block()
        }
        val written = read(topic, records.size)

        assertEquals(records.map(json::writeValueAsString).sorted(), written.map { it.value() }.sorted())
        assertEquals(then, written.groupBy({ it.key() }, { op(it.value()) }))
    }

    private val server: String get() = System.getProperty("kafka")

    private fun record(
        step: Step,
        version: Long,
    ): Record =
        Record(
            id = "$version",
            time = version,
            tenant = "actionbase",
            database = "shop",
            collection = "likes",
            kind = "edge",
            operation = Operation(step.op, Edge(version, source = "alice", target = step.target)),
            mode = Mode.SYNC,
            actor = "app",
            requestId = "r-1",
            key = "alice:${step.target}",
        )

    private fun op(value: String): Op = Op.valueOf(json.readTree(value)["operation"]["op"].asString().uppercase())

    private fun read(
        topic: String,
        count: Int,
    ): List<ConsumerRecord<String, String>> =
        KafkaConsumer(mapOf("bootstrap.servers" to server), StringDeserializer(), StringDeserializer()).use { consumer ->
            consumer.partitionsFor(topic).map { TopicPartition(topic, it.partition()) }.let {
                consumer.assign(it)
                consumer.seekToBeginning(it)
            }
            generateSequence { consumer.poll(Duration.ofSeconds(1)).toList() }
                .take(30)
                .runningReduce { read, more -> read + more }
                .first { it.size >= count }
        }
}
