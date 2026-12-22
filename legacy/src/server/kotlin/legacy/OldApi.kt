package legacy

import com.kakao.actionbase.engine.json
import org.springframework.boot.web.server.reactive.context.ReactiveWebServerApplicationContext
import org.springframework.http.HttpMethod
import org.springframework.http.HttpMethod.DELETE
import org.springframework.http.HttpMethod.GET
import org.springframework.http.HttpMethod.POST
import org.springframework.http.HttpMethod.PUT
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.http.ResponseEntity
import org.springframework.http.server.reactive.ServerHttpRequest
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.NullNode
import tools.jackson.databind.node.ObjectNode

private const val DB = "/graph/v3/databases"
private const val T = "$DB/{d}/tables/{t}"
private const val Q = "/queue/v1/namespaces/{d}/queues"
private const val V2 = "/graph/v2/service/{d}"
private const val C = "/v4/databases/{d}/collections/{t}"

class Call(
    val method: HttpMethod,
    val path: String,
    val query: Map<String, Any?> = emptyMap(),
    val body: JsonNode? = null,
    val reply: (JsonNode) -> JsonNode = { it },
)

class Old(
    val path: Map<String, String>,
    val query: Map<String, String>,
    val body: JsonNode,
)

/** Turns a v2 or v3 request into one request to the v4 API of the same server, and its answer back. */
@RestController
class OldApi(
    private val server: ReactiveWebServerApplicationContext,
) {
    private val client by lazy { WebClient.create("http://localhost:${server.webServer!!.port}") }
    private val routes = mutableListOf<Triple<HttpMethod, Regex, (Old) -> Call>>()

    @RequestMapping("/graph/**", "/queue/**")
    fun handle(
        request: ServerHttpRequest,
        @RequestBody(required = false) body: ByteArray?,
    ): Mono<ResponseEntity<JsonNode>> {
        val path = request.path.value()
        val (_, pattern, toCall) =
            routes.find { (method, pattern) -> method == request.method && pattern.matches(path) }
                ?: return Mono.just(ResponseEntity.notFound().build())
        val old = Old(pattern.names().associateWith { pattern.matchEntire(path)!!.groups[it]!!.value }, request.queryParams.toSingleValueMap(), body?.let(json::readTree) ?: NullNode.instance)
        return send(old, toCall(old))
    }

    private fun send(
        old: Old,
        call: Call,
    ): Mono<ResponseEntity<JsonNode>> {
        val query = call.query.filterValues { it != null }
        val uri = call.path + query.keys.joinToString("&", "?") { "$it={$it}" }
        return client
            .method(call.method)
            .uri(uri, old.path + query)
            .let { if (call.body == null) it else it.contentType(APPLICATION_JSON).bodyValue(call.body) }
            .exchangeToMono { answer ->
                answer.toEntity(JsonNode::class.java).map { entity ->
                    val status = if (entity.statusCode == HttpStatus.CREATED) HttpStatus.OK else entity.statusCode
                    ResponseEntity.status(status).body(entity.body?.let { if (status.isError) it else call.reply(it) })
                }
            }
    }

    private fun on(
        method: HttpMethod,
        vararg paths: String,
        call: (Old) -> Call,
    ) = paths.forEach { path -> routes += Triple(method, Regex(path.replace(Regex("\\{(\\w+)}"), "(?<$1>[^/]+)")), call) }

    private fun Regex.names(): List<String> = Regex("\\(\\?<(\\w+)>").findAll(pattern).map { it.groupValues[1] }.toList()

    init {
        on(GET, "/graph/v2", "/graph/v3") { Call(GET, "/v4") }

        define(DB, "/{d}", "/v4/databases", "databases", ::databaseToV4, ::databaseToV3)
        define("$DB/{d}/tables", "/{t}", "/v4/databases/{d}/collections", "collections", ::tableToV4, ::tableToV3)
        define("$DB/{d}/aliases", "/{t}", "/v4/databases/{d}/aliases", "aliases", ::aliasToV4, ::aliasToV3)
        define(Q, "/{t}", "/v4/databases/{d}/queues", "queues", ::queueToV4, ::queueToV3)
        on(PUT, "$Q/{t}/enable") { Call(PUT, "/v4/databases/{d}/queues/{t}", body = obj("active" to true), reply = ::queueToV3) }
        on(PUT, "$Q/{t}/disable") { Call(PUT, "/v4/databases/{d}/queues/{t}", body = obj("active" to false), reply = ::queueToV3) }

        on(POST, V2) { Call(POST, "/v4/databases", body = databaseToV4(serviceToV3(it))) }
        on(GET, V2) { Call(GET, "/v4/databases/{d}") { found -> serviceToV2(databaseToV3(found)) } }
        on(POST, "$V2/label/{t}") { Call(POST, "/v4/databases/{d}/collections", body = tableToV4(labelToV3(it))) }
        on(GET, "$V2/label/{t}") { Call(GET, C) { found -> labelToV2(tableToV3(found)) } }
        on(POST, "$V2/alias/{t}") { Call(POST, "/v4/databases/{d}/aliases", body = aliasToV4(aliasV2ToV3(it))) }
        on(GET, "$V2/alias/{t}") { Call(GET, "/v4/databases/{d}/aliases/{t}") { found -> aliasToV2(aliasToV3(found)) } }
        on(POST, "/graph/v2/edge") { old ->
            val (database, table) = old.body["label"].asString().split(".")
            Call(POST, "/v4/databases/$database/collections/$table/edges", body = edgesV2ToV4(old.body)) { obj("result" to resultsToV3(it)) }
        }

        on(POST, "$T/(multi-)?edges") { Call(POST, "$C/edges", body = mutationsToV4(it.body), reply = ::mutationReply) }
        on(POST, "$T/(multi-)?edges/sync") { Call(POST, "$C/edges", mapOf("mode" to "sync"), mutationsToV4(it.body), ::mutationReply) }
        on(POST, "$T/vertices") { Call(POST, "$C/vertices", body = mutationsToV4(it.body), reply = ::mutationReply) }
        on(POST, "$T/edges/get") {
            Call(GET, "$C/edges", mapOf("source" to it.body["source"].csv(), "target" to it.body["target"].csv()), reply = ::pageToV3)
        }
        on(GET, "$T/vertices/get") { Call(GET, "$C/vertices", mapOf("ids" to it.query["id"])) }
        on(GET, "$T/edges/scan/{i}") { Call(GET, "$C/indexes/{i}/edges", scan(it.query), reply = ::pageToV3) }
        on(DELETE, "$T/edges/scan/{i}") { Call(DELETE, "$C/indexes/{i}/edges", scan(it.query)) }
        on(POST, "/graph/v3/query") { old ->
            val step = old.body["fetch"].single() as ObjectNode
            require(step["type"].asString() == "SCAN") { "Only a single scan has a v4 counterpart" }
            val query = step.properties().filter { it.value.isValueNode }.associate { it.key to it.value.asString() }
            Call(
                GET,
                "/v4/databases/${query["database"]}/collections/${query["table"]}/indexes/${query["index"]}/edges",
                scan(query + ("start" to step["source"]["value"].csv())),
            ) { obj("items" to listOf(obj("name" to query["name"], "data" to it["edges"], "rows" to it["edges"].size()))) }
        }

        on(POST, "$Q/{t}/messages") { Call(POST, "/v4/databases/{d}/queues/{t}/messages", body = it.body, reply = ::sentToV3) }
        on(GET, "$Q/{t}/partitions") { Call(GET, "/v4/databases/{d}/queues/{t}", reply = ::queueToV3) }
        on(GET, "$Q/{t}/partitions/{p}/poll") { old ->
            val query = mapOf("after" to old.query["offset"], "until" to old.query["until"], "limit" to old.query["limit"])
            Call(GET, "/v4/databases/{d}/queues/{t}/partitions/{p}/messages", query) { polledToV3(it, old) }
        }
        on(DELETE, "$Q/{t}/partitions/{p}/messages") { old ->
            Call(DELETE, "/v4/databases/{d}/queues/{t}/partitions/{p}/messages", mapOf("until" to old.query["offset"])) {
                obj("namespace" to old.path["d"], "queue" to old.path["t"], "partition" to old.path["p"]!!.toInt(), "committed" to it["deleted"])
            }
        }
    }

    private fun define(
        base: String,
        name: String,
        v4: String,
        list: String,
        toV4: (JsonNode) -> JsonNode,
        toV3: (JsonNode) -> JsonNode,
    ) {
        on(GET, base) { Call(GET, v4, it.query) { found -> json.valueToTree(found[list].toList().map(toV3)) } }
        on(POST, base) { Call(POST, v4, body = toV4(it.body), reply = toV3) }
        on(GET, base + name) { Call(GET, v4 + name, reply = toV3) }
        on(PUT, base + name) { Call(PUT, v4 + name, body = toV4(it.body), reply = toV3) }
        on(DELETE, base + name) { Call(DELETE, v4 + name) }
    }

    private fun scan(query: Map<String, String>): Map<String, Any?> =
        mapOf(
            (if (query["direction"] == "IN") "target" else "source") to query["start"],
            "range" to query["ranges"],
            "filter" to query["filters"],
            "cursor" to query["offset"],
            "limit" to query["limit"],
        )
}

private fun JsonNode.csv(): String = joinToString(",") { it.asString() }

fun obj(vararg fields: Pair<String, Any?>): JsonNode = json.valueToTree(linkedMapOf(*fields))
