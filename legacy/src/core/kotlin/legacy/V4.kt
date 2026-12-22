package legacy

import com.kakao.actionbase.codec.Edge
import com.kakao.actionbase.codec.Event
import com.kakao.actionbase.codec.Field
import com.kakao.actionbase.codec.Json
import com.kakao.actionbase.codec.Layout
import com.kakao.actionbase.codec.Op
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.codec.Property
import com.kakao.actionbase.codec.RowReader
import com.kakao.actionbase.codec.RowWriter
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.State
import com.kakao.actionbase.codec.Type
import com.kakao.actionbase.codec.event
import com.kakao.actionbase.codec.hash
import com.fasterxml.jackson.databind.JsonNode
import java.util.concurrent.ConcurrentHashMap

/** v3 passed hash codes around where v4 passes names. Every name hashed through a shim is remembered here. */
object Names {
    private val byCode = ConcurrentHashMap<Int, String>()

    @JvmStatic
    fun code(name: String): Int = hash(name).also { byCode[it] = name }

    fun of(code: Int): String = checkNotNull(byCode[code]) { "compat: no name was ever hashed to $code" }
}

/** A v4 layout for a table that v3 knows only by its code. */
fun layout(
    tableCode: Int,
    schema: Schema,
): Layout = Layout("", schema).also { Layout::class.java.getDeclaredField("table").apply { isAccessible = true }.setInt(it, tableCode) }

/** A v4 layout that decodes every stored property code, naming it by its number. */
fun codedLayout(): Layout =
    Layout("", Schema.Vertex(text)).also {
        Layout::class.java.getDeclaredField("names").apply { isAccessible = true }.set(
            it,
            object : AbstractMap<Int, String>() {
                override val entries = emptySet<Map.Entry<Int, String>>()

                override fun get(key: Int): String? = key.toString().takeUnless { key in timestamps }
            },
        )
    }

internal fun Layout.head(
    node: Any,
    type: Byte,
): RowWriter =
    Layout::class.java
        .getDeclaredMethod("head", Any::class.java, Byte::class.java)
        .apply { isAccessible = true }
        .invoke(this, node, type) as RowWriter

@get:JvmName("getText")
val text = Field(Type.STRING)

private val timestamps = setOf(hash("__InsertTs__"), hash("__DeleteTs__"))

fun properties(
    names: Collection<String>,
    nullable: (String) -> Boolean = { true },
): List<Property> = names.distinct().map { Property(it, Type.STRING, nullable(it)) }

fun parts(row: ByteArray): List<Any?> = RowReader(row).remaining()

fun Any?.v4Value(): Any? = if (this is JsonNode && !isNull) Json(toString()) else this

fun transit(
    state: State,
    op: String,
    version: Long,
    properties: Map<String, Any?>,
    nullable: Map<String, Boolean>,
): State {
    val schema =
        Schema.Edge(
            text,
            text,
            nullable.map { (name, nullable) -> Property(name, properties[name]?.let(::typeOf) ?: Type.STRING, nullable) },
        )
    val event = schema.event(Operation(Op.valueOf(op), Edge(version, source = "s", target = "t", properties = properties)))
    return Layout("", schema).next(state, event)
}

/** v3 marks why a value is empty, v4 stores a plain null. Returns the v3 mark for a null written by this event. */
fun mark(
    before: Any?,
    after: State,
    name: String,
    op: String,
    version: Long,
    properties: Map<String, Any?>,
): Any? =
    when {
        after[name] != null -> after[name]
        after.properties.getValue(name).version != version -> before
        op == "DELETE" -> "__DELETED__"
        op == "UPDATE" && name !in properties -> before
        else -> "__UNSET__"
    }

private fun typeOf(value: Any): Type =
    when (value) {
        is Boolean -> Type.BOOLEAN
        is Byte -> Type.BYTE
        is Short -> Type.SHORT
        is Int -> Type.INT
        is Long -> Type.LONG
        is Float -> Type.FLOAT
        is Double -> Type.DOUBLE
        else -> Type.STRING
    }
