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

@SpringBootTest(webEnvironment = RANDOM_PORT)
class DocumentTest(
    @LocalServerPort private val port: Int,
    @Autowired private val requestMappingHandlerMapping: RequestMappingHandlerMapping,
) {
    @TestFactory
    fun `문서의 예제는 적힌 대로 동작한다`(): List<DynamicTest> =
        pages.flatMap(EXAMPLE::findAll).map { it.destructured }.map { (request, status, body) ->
            dynamicTest(request) { assertEquals(Reply(status, body), run(request)) }
        }

    @Test
    fun `문서와 서버의 경로 목록이 같다`() = assertEquals(served().joinToString("\n"), documented().joinToString("\n"))

    private fun run(request: String): Reply =
        request
            .replaceFirst("curl", "curl -qsw '\\n%{http_code}'")
            .replace("localhost:8080", "localhost:$port")
            .let { ProcessBuilder("bash", "-c", it).start() }
            .inputReader()
            .readText()
            .let { Reply(it.substringAfterLast("\n"), it.substringBeforeLast("\n")) }

    private fun documented(): List<String> = pages.flatMap(ENDPOINT::findAll).map { it.groupValues[1].unnamed() }.sorted()

    private fun served(): List<String> =
        requestMappingHandlerMapping.handlerMethods.keys
            .flatMap { route ->
                route.methodsCondition.methods.flatMap { method -> route.patternsCondition.patterns.map { "$method $it" } }
            }.flatMap(::choices)
            .filter { "/v4/" in it }
            .map { it.unnamed() }
            .sorted()

    private fun choices(route: String): List<String> =
        CHOICE.find(route)?.let { found -> found.groupValues[1].split("|").map { route.replace(found.value, it) } } ?: listOf(route)

    private fun String.unnamed(): String = replace(Regex("\\{\\w+}"), "{}")

    private data class Reply(
        val status: String,
        val body: JsonNode,
    ) {
        constructor(status: String, text: String) : this(status, yaml.readTree(text.replace(CHANGING, "0")))
    }

    private companion object {
        val EXAMPLE = Regex("```bash\n(curl .*?)\n```\n\n```http\nHTTP/1.1 (\\d+).*?\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val ENDPOINT = Regex("^\\| `([A-Z]+ /v4/\\S+)`", RegexOption.MULTILINE)
        val CHOICE = Regex("\\{\\w+:(.*?)}")
        val CHANGING = Regex("(?<=(created|updated)At\": ?)\\d+|\\b01[0-9A-Z]{24}\\b")
        val pages =
            listOf("quick-start", "index", "metadata", "mutation", "query", "queue")
                .map { File("../website/src/content/docs/${if (it == "quick-start") "" else "api-references/"}$it.mdx").readText() }
    }
}
