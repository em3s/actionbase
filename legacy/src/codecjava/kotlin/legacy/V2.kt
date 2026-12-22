package legacy

import com.kakao.actionbase.codec.Direction
import com.kakao.actionbase.codec.Directions
import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Index
import com.kakao.actionbase.codec.IndexField
import com.kakao.actionbase.codec.Layout
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Order
import com.kakao.actionbase.codec.Property
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.codec.Vertex
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.codec.event
import com.kakao.actionbase.v2.core.code.DecodedEdge
import com.kakao.actionbase.v2.core.code.TypedKeyFieldValue
import com.kakao.actionbase.v2.core.code.VersionValue
import com.kakao.actionbase.v2.core.edge.BulkLoadEdge
import com.kakao.actionbase.v2.core.edge.BulkLoadVertex
import com.kakao.actionbase.v2.core.edge.Edge
import com.kakao.actionbase.v2.core.metadata.EncodedEdgeType
import com.kakao.actionbase.v2.core.metadata.LabelDTO
import com.kakao.actionbase.v2.core.metadata.LabelType
import com.kakao.actionbase.v2.core.types.DataType
import com.kakao.actionbase.v2.core.types.EdgeSchema
import com.kakao.actionbase.v2.core.types.VertexField
import com.kakao.actionbase.codec.Edge as V4Edge
import com.kakao.actionbase.v2.core.metadata.Direction as V2Direction

private const val ID = "_id"
private const val SALT = 4

/** Maps the v2 label model to a v4 schema and runs the v4 codec with it. */
object V2 {
    @JvmStatic
    fun load(
        label: LabelDTO,
        edge: BulkLoadEdge,
    ): List<TypedKeyFieldValue<ByteArray>> =
        if (label.type == LabelType.VERTEX) {
            load(label, edge.isActive, Vertex(edge.ts, edge.src, edge.props))
        } else {
            Layout(label.name, label.toV4()).load(Operation(op(edge.isActive), edge.toV4())).map(::row)
        }

    @JvmStatic
    fun load(
        label: LabelDTO,
        vertex: BulkLoadVertex,
    ): List<TypedKeyFieldValue<ByteArray>> = load(label, vertex.isActive, Vertex(vertex.ts, vertex.id, vertex.props))

    @JvmStatic
    fun validate(
        schema: EdgeSchema,
        edge: Edge,
    ) {
        schema.toV4().event(Operation(Op.INSERT, edge.toV4()))
    }

    @JvmStatic
    fun counterKey(
        edge: Edge,
        direction: V2Direction,
        table: Int,
    ): ByteArray =
        layout(table, Schema.Edge(text, text))
            .countKey(if (direction == V2Direction.OUT) edge.src else edge.tgt, Direction.valueOf(direction.name))

    @JvmStatic
    fun decode(
        key: ByteArray,
        value: ByteArray,
        names: Map<Int, String>,
    ): DecodedEdge {
        val parts = parts(key.copyOfRange(SALT, key.size))
        val type = EncodedEdgeType.of(parts[2] as Byte)
        val name = { code: String -> names[code.toInt()] ?: code }
        return if (type == EncodedEdgeType.HASH_EDGE_TYPE) {
            val state = codedLayout().decodeState(value)
            val values = state.properties.entries.associate { (code, it) -> name(code) to VersionValue(it.version, it.value) }
            DecodedEdge(state.active, state.version, parts[0], parts[3], values, null, parts[1] as Int, type)
        } else {
            val values = parts(value)
            val properties = values.drop(1).chunked(2).associate { (code, it) -> name(code.toString()) to VersionValue.noVersionValue(it) }
            DecodedEdge(true, values[0] as Long, parts[0], parts.last(), properties, V2Direction.of(parts[3] as Byte), parts[1] as Int, type)
        }
    }

    fun LabelDTO.toV4(): Schema {
        val direction = Directions.valueOf(dirType.name)
        val indexes = indices.map { index -> Index(index.name, index.fields.map { IndexField(fieldName(it.name), Order.valueOf(it.order.name)) }) }
        val properties = schema.fields.filter { it.name != ID }.map { Property(it.name, it.type.toV4(), it.isNullable) }
        return when (type) {
            LabelType.HASH -> Schema.Edge(schema.src.toV4(), schema.tgt.toV4(), properties, direction)
            LabelType.INDEXED -> Schema.Edge(schema.src.toV4(), schema.tgt.toV4(), properties, direction, indexes)
            LabelType.IMMUTABLE_INDEXED -> Schema.ImmutableEdge(schema.src.toV4(), schema.tgt.toV4(), properties, direction, indexes)
            LabelType.MULTI_EDGE -> Schema.MultiEdge(id(), schema.src.toV4(), schema.tgt.toV4(), properties, direction, indexes)
            LabelType.VERTEX -> Schema.Vertex(schema.src.toV4(), properties)
            else -> throw UnsupportedOperationException("$type has no counterpart in v4")
        }
    }

    private fun load(
        label: LabelDTO,
        active: Boolean,
        vertex: Vertex,
    ): List<TypedKeyFieldValue<ByteArray>> {
        require(label.type == LabelType.VERTEX) { "compat: a vertex needs a VERTEX label, got ${label.type}" }
        return Layout(label.name, label.toV4()).load(Operation(op(active), vertex = vertex)).map(::row)
    }

    private fun op(active: Boolean) = if (active) Op.INSERT else Op.DELETE

    /** v3 bulk files carry a counter row as an empty key whose value is the counter key. */
    private fun row(write: Write): TypedKeyFieldValue<ByteArray> =
        when (write) {
            is Write.Put -> TypedKeyFieldValue(EncodedEdgeType.of(typeOf(write.key)), write.key, null, write.value, null)
            is Write.Increment -> TypedKeyFieldValue(EncodedEdgeType.COUNTER_EDGE_TYPE, ByteArray(0), null, write.key, null)
            is Write.Delete -> error("A bulk load never deletes")
        }

    private fun typeOf(key: ByteArray): Byte = parts(key.copyOfRange(SALT, key.size))[2] as Byte

    private fun Edge.toV4() = V4Edge(ts, props[ID], src, tgt, (props - ID).mapValues { it.value.v4Value() })

    private fun EdgeSchema.toV4() = Schema.Edge(src.toV4(), tgt.toV4(), fields.map { Property(it.name, it.type.toV4(), it.isNullable) })

    private fun LabelDTO.id() = Field((schema.getField(ID)?.type ?: DataType.STRING).toV4())

    private fun VertexField.toV4() = Field(dataType.toV4())

    private fun DataType.toV4(): Type = if (this == DataType.JSON) Type.OBJECT else Type.valueOf(name)

    private fun fieldName(name: String): String = mapOf("ts" to "version", "src" to "source", "tgt" to "target")[name] ?: name
}
