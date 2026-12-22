package legacy

import com.kakao.actionbase.engine.json
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

private fun JsonNode.rename(vararg names: Pair<String, String>): JsonNode =
    if (this !is ObjectNode) this else obj(*properties().map { (key, value) -> (names.toMap()[key] ?: key) to value }.toTypedArray())

private fun JsonNode.with(
    field: String,
    change: (JsonNode) -> Any?,
): JsonNode = if (this is ObjectNode && has(field)) obj(*properties().map { (k, v) -> k to if (k == field) change(v) else v }.toTypedArray()) else this

private fun JsonNode.without(vararg names: String): JsonNode =
    if (this is ObjectNode) obj(*properties().filter { it.key !in names }.map { it.key to it.value }.toTypedArray()) else this

private fun JsonNode.each(change: (JsonNode) -> JsonNode): List<JsonNode> = toList().map(change)

private fun JsonNode.camel(): String = asString().lowercase().replace(Regex("_(\\w)")) { it.groupValues[1].uppercase() }

private val KINDS = mapOf("edge" to "edge", "multiEdge" to "multiEdge", "multiedge" to "multiEdge", "immutableEdge" to "immutableEdge", "vertex" to "vertex")
private val DATASTORE = Regex("datastore://([^/]+)/([^/]+)")

fun databaseToV4(body: JsonNode) = body.rename("comment" to "description")

fun databaseToV3(body: JsonNode) = body.rename("description" to "comment").without("audit")

fun aliasToV4(body: JsonNode) = body.rename("comment" to "description", "table" to "collection")

fun aliasToV3(body: JsonNode) = body.rename("description" to "comment", "collection" to "table").without("audit")

fun queueToV4(body: JsonNode) = body.with("storage", ::storageToV4)

fun queueToV3(body: JsonNode) = body.rename("database" to "namespace", "description" to "comment").with("storage", ::storageToV3).without("audit")

fun tableToV4(body: JsonNode) =
    body
        .rename("table" to "collection", "comment" to "description")
        .with("storage", ::storageToV4)
        .with("schema", ::schemaToV4)

fun tableToV3(body: JsonNode) =
    body
        .rename("collection" to "table", "description" to "comment")
        .with("storage", ::storageToV3)
        .with("schema", ::schemaToV3)
        .without("audit")
        .let { obj("type" to body["schema"]["type"], *it.properties().map { (k, v) -> k to v }.toTypedArray()) }

private fun storageToV4(uri: JsonNode) = DATASTORE.matchEntire(uri.asString())?.destructured?.let { (ns, table) -> "$ns.$table" } ?: uri

private fun storageToV3(name: JsonNode) = "datastore://" + name.asString().replaceFirst(".", "/")

/** v4 has no groups and caches, the migration drops them. */
private fun schemaToV4(schema: JsonNode): JsonNode {
    val field = { node: JsonNode -> node.rename("comment" to "description") }
    return schema
        .without("groups", "caches")
        .with("type") { type -> type.camel().let { KINDS[it] ?: KINDS[type.asString()] ?: it } }
        .with("id", field)
        .with("source", field)
        .with("target", field)
        .with("properties") { it.each(field) }
        .with("indexes") { indexes ->
            indexes.each { index ->
                index.rename("index" to "name", "comment" to "description").with("fields") { fields -> fields.each { it.rename("field" to "name") } }
            }
        }
}

private fun schemaToV3(schema: JsonNode): JsonNode {
    val field = { node: JsonNode -> node.rename("description" to "comment") }
    return schema
        .with("id", field)
        .with("source", field)
        .with("target", field)
        .with("properties") { it.each(field) }
        .with("direction") { it.asString().uppercase() }
        .with("indexes") { indexes ->
            indexes.each { index ->
                index.rename("name" to "index", "description" to "comment").with("fields") { fields ->
                    fields.each { it.rename("name" to "field").with("order") { order -> order.asString().uppercase() } }
                }
            }
        }
}

fun serviceToV3(old: Old) = obj("database" to old.path["d"], "comment" to old.body["desc"])

fun serviceToV2(database: JsonNode) = database.rename("database" to "name", "comment" to "desc")

fun aliasV2ToV3(old: Old) =
    obj("alias" to old.path["t"], "table" to old.body["target"].asString().substringAfter("."), "comment" to old.body["desc"])

fun aliasToV2(alias: JsonNode) =
    obj(
        "name" to alias.path("database", "alias"),
        "target" to alias.path("database", "table"),
        "desc" to alias["comment"],
        "active" to alias["active"],
    )

private fun JsonNode.path(vararg names: String) = names.joinToString(".") { this[it].asString() }

private val LABELS = mapOf("INDEXED" to "EDGE", "HASH" to "EDGE", "MULTI_EDGE" to "MULTI_EDGE", "IMMUTABLE_INDEXED" to "IMMUTABLE_EDGE")

fun labelToV3(old: Old): JsonNode {
    val schema = old.body["schema"]
    val field = { node: JsonNode -> node.rename("desc" to "comment").with("type") { it.asString().lowercase() } }
    val (ids, fields) = schema["fields"].toList().map(field).partition { it["name"].asString() == "_id" }
    val body =
        mapOf(
            "type" to LABELS[old.body["type"].asString()],
            "source" to field(schema["src"]),
            "target" to field(schema["tgt"]),
            "properties" to fields,
            "direction" to old.body["dirType"],
        ) + ids.map { "id" to it.without("name", "nullable") }
    return obj("table" to old.path["t"], "comment" to old.body["desc"], "schema" to body, "storage" to old.body["storage"])
}

fun labelToV2(table: JsonNode): JsonNode {
    val schema = table["schema"]
    val field = { node: JsonNode -> node.rename("comment" to "desc").with("type") { it.asString().uppercase() } }
    val id = schema["id"]?.let { obj("name" to "_id", "nullable" to false, *field(it).properties().map { (k, v) -> k to v }.toTypedArray()) }
    return obj(
        "name" to table.path("database", "table"),
        "desc" to table["comment"],
        "schema" to obj("src" to field(schema["source"]), "tgt" to field(schema["target"]), "fields" to listOfNotNull(id) + schema["properties"].toList().map(field)),
        "dirType" to schema["direction"],
        "storage" to table["storage"],
        "active" to table["active"],
    )
}

fun mutationsToV4(body: JsonNode) =
    body.rename("mutations" to "operations").with("operations") { all ->
        all.each { it.rename("type" to "op").with("op") { op -> op.asString().lowercase() } }
    }

fun edgesV2ToV4(body: JsonNode) =
    obj(
        "operations" to
            body["edges"].toList().map {
                obj("op" to "insert", "edge" to it.rename("ts" to "version", "src" to "source", "tgt" to "target", "props" to "properties"))
            },
    )

fun resultsToV3(body: JsonNode): List<JsonNode> = body["results"].each { result -> result.with("status") { it.asString().uppercase() } }

fun mutationReply(body: JsonNode) = obj("results" to resultsToV3(body))

fun pageToV3(body: JsonNode) =
    obj(
        "edges" to body["edges"],
        "count" to body["edges"].size(),
        "offset" to body["nextCursor"],
        "hasNext" to (body["nextCursor"]?.isNull == false),
    )

fun sentToV3(body: JsonNode) = resultsToV3(body).let { all -> obj("accepted" to all.count { it["status"].asString() == "CREATED" }, "results" to all) }

/** v4 does not say whether there is more, a full page stands for it. */
fun polledToV3(
    body: JsonNode,
    old: Old,
) = obj(
    "messages" to body["messages"].toList().map { json.valueToTree<ObjectNode>(it).put("partition", old.path["p"]!!.toInt()) },
    "offset" to body["next"],
    "hasNext" to (body["messages"].size() == old.query["limit"]?.toInt()),
)
