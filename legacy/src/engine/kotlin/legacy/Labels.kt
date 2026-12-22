package legacy

import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Directions
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Mode
import com.kakao.actionbase.v2.core.code.Index
import com.kakao.actionbase.v2.core.code.hbase.Order
import com.kakao.actionbase.v2.core.metadata.DirectionType
import com.kakao.actionbase.v2.core.metadata.LabelDTO
import com.kakao.actionbase.v2.core.metadata.LabelType
import com.kakao.actionbase.v2.core.metadata.MutationMode
import com.kakao.actionbase.v2.core.types.DataType
import com.kakao.actionbase.v2.core.types.EdgeSchema
import com.kakao.actionbase.v2.core.types.Field
import com.kakao.actionbase.v2.core.types.VertexField
import com.kakao.actionbase.v2.core.types.VertexType
import com.kakao.actionbase.v2.engine.entity.EntityName
import com.kakao.actionbase.v2.engine.entity.LabelEntity
import legacy.V2.toV4
import com.kakao.actionbase.v2.core.metadata.Direction as V2Direction

private const val URI = "datastore://"
private const val NAMED = "v3storage."

/** A v3 storage name becomes a table of its own, so that it can be read back. */
fun storageToV4(storage: String): String = if (storage.startsWith(URI)) storage.removePrefix(URI).replaceFirst("/", ".") else NAMED + storage

fun storageToV3(table: String): String = if (table.startsWith(NAMED)) table.removePrefix(NAMED) else URI + table.replaceFirst(".", "/")

fun MutationMode.toV4(): Mode = if (this == MutationMode.IGNORE) throw UnsupportedOperationException("v4 has no IGNORE mode") else Mode.valueOf(name)

fun V2Direction.toV4(): Direction = Direction.valueOf(name)

/** groups, caches, event and readOnly have no v4 counterpart and are dropped, as the migration does. */
fun LabelEntity.toV4(): Collection =
    Collection(
        name.service,
        name.nameNotNull,
        LabelDTO(name.fullQualifiedName, desc, type, schema, dirType, storage, indices, groups, caches, event, readOnly, mode).toV4(),
        storageToV4(storage),
        mode.toV4(),
        desc,
        active,
    )

fun Collection.toV3(): LabelEntity {
    val schema = schema
    val fields = schema.properties.map { Field(it.name, it.type.toV3(), it.nullable) }
    val (src, tgt) =
        when (schema) {
            is Schema.Linked -> VertexField(schema.source.type.vertex()) to VertexField(schema.target.type.vertex())
            is Schema.Vertex -> VertexField(schema.id.type.vertex()) to VertexField(VertexType.STRING)
        }
    val id = (schema as? Schema.MultiEdge)?.let { listOf(Field("_id", it.id.type.toV3(), false)) }.orEmpty()
    return LabelEntity(
        active = active,
        name = EntityName(database, collection),
        desc = description,
        type =
            when (schema) {
                is Schema.MultiEdge -> LabelType.MULTI_EDGE
                is Schema.ImmutableEdge -> LabelType.IMMUTABLE_INDEXED
                is Schema.Vertex -> LabelType.VERTEX
                is Schema.Edge -> if (schema.indexes.isEmpty() && schema.direction == Directions.OUT) LabelType.HASH else LabelType.INDEXED
            },
        schema = EdgeSchema(src, tgt, id + fields),
        dirType = DirectionType.valueOf(schema.direction.name),
        storage = storageToV3(storage),
        indices = schema.indexes.map { index -> Index(index.name, index.fields.map { Index.Field(fieldToV3(it.name), Order.valueOf(it.order.name)) }) },
        mode = MutationMode.valueOf(mode.name),
    )
}

private val FIELDS = mapOf("ts" to "version", "src" to "source", "tgt" to "target")

fun fieldToV4(name: String): String = FIELDS[name] ?: name

private fun fieldToV3(name: String): String = FIELDS.entries.find { it.value == name }?.key ?: name

private fun Type.toV3(): DataType = if (this == Type.OBJECT) DataType.JSON else DataType.valueOf(name)

private fun Type.vertex(): VertexType = VertexType.valueOf(name)

fun mode(name: String): Mode = MutationMode.valueOf(name).toV4()
