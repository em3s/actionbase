package com.kakao.actionbase.server

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.openStorage
import com.kakao.actionbase.server.ScenarioTest.Call
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import com.kakao.actionbase.test.yaml
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.test.web.reactive.server.WebTestClient
import java.util.HexFormat

@EnabledIfSystemProperty(named = "storage", matches = ".*hbase.*")
@SpringBootTest(
    webEnvironment = RANDOM_PORT,
    properties = [
        "actionbase.storage.type=hbase",
        "actionbase.storage.system-table=contract.system_\${random.uuid}",
        "actionbase.storage.options.compression=GZ",
        "actionbase.storage.options.hbase.zookeeper.quorum=\${HBASE_ZOOKEEPER_QUORUM:127.0.0.1}",
    ],
)
@AutoConfigureWebTestClient(timeout = "30s")
class StoredRowsTest(
    @Autowired private val client: WebTestClient,
    @Autowired settings: Settings,
) {
    private val storage = openStorage("hbase", settings.storage.options)
    private val name = "contract.rows_${System.nanoTime()}"
    private val hex = HexFormat.of()

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "v3-rows.yaml")
    fun `rows v3 left in HBase are read and continued`(
        given: Stored,
        `when`: List<Call>,
        then: List<JsonNode>,
    ) {
        storage.create(name).block()
        storage.table(name).write(given.rows.map { (key, value) -> Write.Put(hex.parseHex(key), hex.parseHex(value)) }).block()

        send(Call(post = "", body = yaml.readTree("{database: shop}")))
        send(given.definition.copy(body = (given.definition.body as ObjectNode).put("storage", name)))
        assertEquals(given.rows, rows())

        `when`.zip(then).forEach { (call, expected) ->
            val reply = send(call)
            assertEquals(expected.toPrettyString(), reply.retain(expected.fieldNames().asSequence().toList()).toPrettyString())
        }
    }

    data class Stored(
        val definition: Call,
        val rows: Map<String, String>,
    )

    private fun rows(): Map<String, String> =
        storage
            .table(name)
            .scan(byteArrayOf(), byteArrayOf(), Int.MAX_VALUE)
            .block()!!
            .associate { hex.formatHex(it.key) to hex.formatHex(it.value) }

    private fun send(call: Call): ObjectNode {
        val (method, path) = call.method
        val request = client.method(method).uri("/v4/databases" + if (path!!.isEmpty()) "" else "/shop/$path")
        val reply = call.body?.let { request.contentType(APPLICATION_JSON).bodyValue(it.toString()) } ?: request
        return yaml.readTree(
            reply
                .exchange()
                .expectBody()
                .returnResult()
                .responseBody,
        ) as ObjectNode
    }
}
