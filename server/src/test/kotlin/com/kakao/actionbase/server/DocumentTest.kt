package com.kakao.actionbase.server

import com.fasterxml.jackson.databind.JsonNode
import com.kakao.actionbase.test.yaml
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.web.reactive.result.method.annotation.RequestMappingHandlerMapping
import java.io.File

internal val TIME_OR_ULID = Regex("(?<=(created|updated)At\": ?)\\d+|\\b01[0-9A-Z]{24}\\b")

@SpringBootTest(webEnvironment = RANDOM_PORT)
class DocumentTest(
    @LocalServerPort private val port: Int,
    @Autowired private val requestMappingHandlerMapping: RequestMappingHandlerMapping,
) {
    @TestFactory
    fun `every example in the docs works as written`(): List<DynamicTest> =
        pages
            .flatMap { EXAMPLE.findAll(it) }
            .map { example ->
                val (request, status, body) = example.destructured
                dynamicTest(request) { assertEquals(Reply(status, body), run(request)) }
            }

    @Test
    fun `the docs and the server have the same endpoints`() {
        val documented = pages.flatMap { ENDPOINT.findAll(it) }.map { it.groupValues[1] }
        val served =
            requestMappingHandlerMapping.handlerMethods.keys
                .flatMap { route -> route.patternsCondition.patterns.map { "${route.methodsCondition.methods.single()} $it" } }
                .filter { " /v4" in it }
                .flatMap { route ->
                    val kinds = KINDS.find(route)
                    if (kinds == null) listOf(route) else kinds.groupValues[1].split("|").map { route.replace(kinds.value, it) }
                }
        assertEquals(served.sortedLines(), documented.sortedLines())
    }

    private fun run(request: String): Reply {
        val last = request.lastIndexOf("curl")
        val setup = request.take(last)
        val example = request.drop(last).replaceFirst("curl", "curl -qsw '\\n%{http_code}'")
        val command = "{ true; $setup } > /dev/null 2>&1\n$example".replace("localhost:8080", "localhost:$port")
        val output = ProcessBuilder("bash", "-c", command).start().inputReader().readText()
        return Reply(output.substringAfterLast("\n"), output.substringBeforeLast("\n"))
    }

    private fun List<String>.sortedLines(): String = map { it.replace(VARIABLE, "{}") }.sorted().joinToString("\n")

    private data class Reply(
        val status: String,
        val body: JsonNode,
    ) {
        constructor(status: String, body: String) : this(status, yaml.readTree(body.replace(TIME_OR_ULID, "0")))
    }

    private companion object {
        val EXAMPLE = Regex("```bash\n(curl .*?)\n```\n\n```http\nHTTP/1.1 (\\d+).*?\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val ENDPOINT = Regex("^\\| `([A-Z]+ /v4\\S*)`", RegexOption.MULTILINE)
        val KINDS = Regex("\\{\\w+:(.*?)}")
        val VARIABLE = Regex("\\{\\w+}")

        val pages =
            listOf(
                "src/content/docs/quick-start.mdx",
                "src/content/docs/api-references/index.mdx",
                "src/content/docs/api-references/metadata.mdx",
                "src/content/docs/api-references/mutation.mdx",
                "src/content/docs/api-references/query.mdx",
                "src/content/docs/api-references/queue.mdx",
                "public/AGENTS.md",
            ).map { File("../website/$it").readText() }
    }
}
