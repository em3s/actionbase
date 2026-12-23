package com.kakao.actionbase.server

import com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.json.JsonMapper
import com.kakao.actionbase.test.ObjectSource
import com.kakao.actionbase.test.ObjectSourceParameterizedTest
import com.kakao.actionbase.test.yaml
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInfo
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.test.web.reactive.server.WebTestClient
import java.io.File

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "30s")
class ScenarioTest(
    @Autowired private val client: WebTestClient,
) {
    private val database = "shop_${System.nanoTime()}"
    private lateinit var test: TestInfo

    @BeforeEach
    fun remember(info: TestInfo) {
        test = info
    }

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "scenarios/state.yaml")
    fun `the highest version wins`(
        given: List<Call>,
        `when`: Call,
        then: Map<String, JsonNode>,
    ) = verify(given, `when`, then)

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "scenarios/query.yaml")
    fun `queries show what was written`(
        given: List<Call>,
        `when`: Call,
        then: Map<String, JsonNode>,
    ) = verify(given, `when`, then)

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "scenarios/kinds.yaml")
    fun `each kind follows its own rules`(
        given: List<Call>,
        `when`: Call,
        then: Map<String, JsonNode>,
    ) = verify(given, `when`, then)

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "scenarios/metadata.yaml")
    fun `definitions change safely`(
        given: List<Call>,
        `when`: Call,
        then: Map<String, JsonNode>,
    ) = verify(given, `when`, then)

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "scenarios/errors.yaml")
    fun `a bad request is refused with a reason and changes nothing`(
        given: List<Call>,
        `when`: Call,
        then: Map<String, JsonNode>,
    ) = verify(given, `when`, then)

    data class Call(
        val post: String? = null,
        val put: String? = null,
        val get: String? = null,
        val delete: String? = null,
        val body: JsonNode? = null,
    ) {
        val method =
            listOf(HttpMethod.POST to post, HttpMethod.PUT to put, HttpMethod.GET to get, HttpMethod.DELETE to delete).single {
                it.second !=
                    null
            }
        val request get() = listOfNotNull("${method.first} /v4/databases/shop/${method.second}", body).joinToString(" ")
    }

    private fun verify(
        given: List<Call>,
        action: Call,
        then: Map<String, JsonNode>,
    ) {
        send(Call(post = "", body = yaml.readTree("{database: $database}"))).shouldSucceed()
        definitions.values.forEach { send(it).shouldSucceed() }
        given.forEach { send(it).shouldSucceed() }
        val reply = "# when\n${check(action, then.getValue("reply"))}"
        val state = (then - "reply").map { (path, expected) -> "# then\n${check(Call(get = path), expected)}" }
        val steps = (given.map { "# given\n${it.request}" } + reply + state).joinToString("\n")
        val example = steps.replace(database, "shop").replace(TIME_OR_ULID, "0")
        examples.getOrPut(test.testMethod.get().name) { mutableListOf() } += "### ${test.displayName}\n\n```http\n$example\n```\n"
    }

    private fun check(
        call: Call,
        expected: JsonNode,
    ): String {
        val reply = send(call)
        assertEquals(expected.has("error"), reply.status >= 400, reply.toString())
        assertEquals(expected.toPrettyString(), reply.content.only(expected).toPrettyString())
        return "${call.request}\n$reply"
    }

    private fun send(call: Call): Reply =
        call.method.let { (method, path) ->
            client
                .method(method)
                .uri("/v4/databases" + if (path!!.isEmpty()) "" else "/$database/$path")
                .contentType(APPLICATION_JSON)
                .run { call.body?.let { bodyValue(it.toString()) } ?: this }
                .exchange()
                .expectBody()
                .returnResult()
                .let { Reply(it.status.value(), it.responseBody?.decodeToString().orEmpty()) }
        }

    private class Reply(
        val status: Int,
        val body: String,
    ) {
        val content: JsonNode get() = if (body.isEmpty()) json.createObjectNode().put("status", status) else json.readTree(body)

        fun shouldSucceed() = assertTrue(status < 400, toString())

        override fun toString() = "$status $body".trim()
    }

    private fun JsonNode.only(expected: JsonNode): JsonNode =
        when {
            expected.isObject && isObject -> {
                yaml.createObjectNode().also { node ->
                    expected.fieldNames().forEach { name -> this[name]?.let { node.set<JsonNode>(name, it.only(expected[name])) } }
                }
            }

            expected.isArray && isArray -> {
                yaml.createArrayNode().also { node -> forEachIndexed { i, item -> node.add(expected[i]?.let { item.only(it) } ?: item) } }
            }

            else -> {
                this
            }
        }

    companion object {
        private val json = JsonMapper()
        private val examples = sortedMapOf<String, MutableList<String>>()

        @AfterAll
        @JvmStatic
        fun document() {
            val output = File("build/scenarios.md").apply { delete() }
            val used = ScenarioTest::class.java.methods.mapNotNull { it.getAnnotation(ObjectSource::class.java)?.file }
            val files = File("src/test/resources/scenarios").listFiles()!!.filter { it.name != "definitions.yaml" }
            assertEquals(files.map { "scenarios/${it.name}" }.sorted(), used.sorted(), "Every scenario file needs one test")
            val strict = yaml.reader().with(STRICT_DUPLICATE_DETECTION)
            val total = files.sumOf { strict.readTree(it.readText()).size() }
            if (examples.values.sumOf { it.size } != total) return
            val intro = "Every case starts with an empty database `shop` and these definitions. Times and ULIDs are shown as 0."
            val setup = definitions.values.joinToString("\n", "```http\n", "\n```\n") { it.request }
            val rules = examples.map { (rule, cases) -> "## $rule\n\n${cases.joinToString("\n")}" }
            output.writeText((listOf("# Scenarios\n", "$intro\n", setup) + rules).joinToString("\n"))
        }

        private val definitions: Map<String, Call> =
            yaml.readValue(
                ScenarioTest::class.java.getResourceAsStream("/scenarios/definitions.yaml"),
                yaml.typeFactory.constructMapType(Map::class.java, String::class.java, Call::class.java),
            )
    }
}
