package com.kakao.actionbase.server

import com.fasterxml.jackson.databind.JsonNode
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
        send(Call(post = "", body = yaml.readTree("{database: $database}")))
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
        reply.shouldContain(expected)
        return "${call.request}\n${reply.joinToString(" ")}"
    }

    private fun send(call: Call): JsonNode =
        call.method.let { (method, path) ->
            client
                .method(method)
                .uri("/v4/databases" + if (path!!.isEmpty()) "" else "/$database/$path")
                .contentType(APPLICATION_JSON)
                .run { call.body?.let { bodyValue(it.toString()) } ?: this }
                .exchange()
                .expectBody()
                .returnResult()
                .let { reply ->
                    yaml.createObjectNode().put("status", reply.status.value()).also { node ->
                        reply.responseBody?.takeIf { it.isNotEmpty() }?.let { node.set<JsonNode>("body", yaml.readTree(it)) }
                    }
                }
        }

    private fun JsonNode.shouldSucceed() = assertTrue(this["status"].asInt() < 400, toString())

    private fun JsonNode.shouldContain(expected: JsonNode) =
        assertEquals(expected.toPrettyString(), (this["body"] ?: this).only(expected).toPrettyString())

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
        private val examples = sortedMapOf<String, MutableList<String>>()

        @AfterAll
        @JvmStatic
        fun document() {
            val total =
                ScenarioTest::class.java.methods
                    .mapNotNull { it.getAnnotation(ObjectSource::class.java) }
                    .sumOf { yaml.readTree(ScenarioTest::class.java.getResourceAsStream("/${it.file}")).size() }
            if (examples.values.sumOf { it.size } < total) return
            val intro = "Every case starts with an empty database `shop` and these definitions. Times and ULIDs are shown as 0."
            val setup = definitions.values.joinToString("\n", "```http\n", "\n```\n") { it.request }
            val rules = examples.map { (rule, cases) -> "## $rule\n\n${cases.joinToString("\n")}" }
            File("build/scenarios.md").writeText((listOf("# Scenarios\n", "$intro\n", setup) + rules).joinToString("\n"))
        }

        private val definitions: Map<String, Call> =
            yaml.readValue(
                ScenarioTest::class.java.getResourceAsStream("/scenarios/definitions.yaml"),
                yaml.typeFactory.constructMapType(Map::class.java, String::class.java, Call::class.java),
            )
    }
}
