package com.kakao.actionbase.log.s2

import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Record
import com.kakao.actionbase.engine.log.openLog
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.util.UUID

private const val BASIN = "actionbase-log"

private val server: String get() = System.getProperty("s2")

@EnabledIfSystemProperty(named = "s2", matches = ".+", disabledReason = "needs a running s2 lite, set -Ds2=http://host:port")
class S2LogTest {
    data class Step(
        val op: Op,
        val target: String,
    )

    private val streams = List(3) { "wal-${UUID.randomUUID()}" }

    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
        - name: records of one edge keep their order in one stream
          given: [{op: insert, target: phone}, {op: insert, target: book}]
          when: [{op: delete, target: phone}, {op: insert, target: cup}, {op: insert, target: phone}]
          then: {"alice:phone": [insert, delete, insert], "alice:book": [insert], "alice:cup": [insert]}
        """,
    )
    fun `S2 log`(
        given: List<Step>,
        `when`: List<Step>,
        then: Map<String, List<Op>>,
    ) {
        val records = (given + `when`).mapIndexed { version, step -> record(step, version.toLong()) }

        append(records.take(given.size), records.drop(given.size))
        val written = streams.map(::read)

        assertEquals(records.map(json::writeValueAsString).sorted(), written.flatten().sorted())
        assertEquals(then.size, written.sumOf { bodies -> bodies.map(::key).distinct().size })
        assertEquals(then, written.flatten().groupBy(::key, ::op))
    }

    @ObjectSourceParameterizedTest
    @ObjectSource(
        """
        - name: records over the limit of one request are split in order
          given: {records: 1500, memo: 10}
          then: 1500
        - name: records over 1 MiB are split in order
          given: {records: 30, memo: 100000}
          then: 30
        """,
    )
    fun `S2 log splits large requests`(
        given: Map<String, Int>,
        then: Int,
    ) {
        val records = List(given.getValue("records")) { record(Step(Op.INSERT, "phone"), it.toLong(), given.getValue("memo")) }

        append(records)

        assertEquals(List(then) { it.toLong() }, streams.flatMap(::read).map { operation(it)["edge"]["version"].asLong() })
    }

    private fun append(vararg batches: List<Record>) =
        openLog("s2", mapOf("url" to server, "basin" to BASIN, "streams" to streams.joinToString(), "token" to "ignored"))
            .use { log -> batches.forEach { log.append(it).block() } }

    private fun record(
        step: Step,
        version: Long,
        memo: Int = 0,
    ): Record =
        Record(
            id = "$version",
            time = version,
            tenant = "actionbase",
            database = "shop",
            collection = "likes",
            kind = "edge",
            operation =
                Operation(
                    step.op,
                    Edge(
                        version,
                        source = "alice",
                        target = step.target,
                        properties =
                            mapOf("memo" to "m".repeat(memo)),
                    ),
                ),
            mode = Mode.SYNC,
            actor = "app",
            requestId = "r-1",
            key = "alice:${step.target}",
        )

    private fun operation(body: String) = json.readTree(body)["operation"]

    private fun key(body: String): String = operation(body)["edge"].let { "${it["source"].asString()}:${it["target"].asString()}" }

    private fun op(body: String): Op = Op.valueOf(operation(body)["op"].asString().uppercase())

    private fun read(
        stream: String,
        from: Long = 0,
    ): List<String> =
        send(HttpRequest.newBuilder(URI.create("$server/v1/streams/$stream/records?seq_num=$from")).header("S2-Basin", BASIN))
            .let { if (it.statusCode() == 200) json.readTree(it.body())["records"].toList() else emptyList() }
            .let { records ->
                if (records.isEmpty()) {
                    emptyList()
                } else {
                    records.map { it["body"].asString() } + read(stream, records.last()["seq_num"].asLong() + 1)
                }
            }

    companion object {
        @BeforeAll
        @JvmStatic
        fun basin() {
            send(
                HttpRequest
                    .newBuilder(URI.create("$server/v1/basins"))
                    .header("Content-Type", "application/json")
                    .POST(BodyPublishers.ofString("""{"basin":"$BASIN","config":{"create_stream_on_append":true}}""")),
            ).let { check(it.statusCode() in listOf(200, 201, 409)) { it.body() } }
        }

        private fun send(request: HttpRequest.Builder) =
            HttpClient.newHttpClient().use { it.send(request.header("Authorization", "Bearer ignored").build(), BodyHandlers.ofString()) }
    }
}
