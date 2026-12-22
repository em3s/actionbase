package com.kakao.actionbase.v2.engine.label.bytearray

import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.datastore.impl.ByteArrayStore
import com.kakao.actionbase.v2.core.code.EdgeEncoder
import com.kakao.actionbase.v2.engine.Graph
import com.kakao.actionbase.v2.engine.GraphConfig
import com.kakao.actionbase.v2.engine.entity.LabelEntity
import com.kakao.actionbase.v2.engine.label.AbstractLabel
import legacy.NoCdc
import legacy.NoWal
import legacy.toV4

/** A label without a graph, so it gets a v4 engine of its own. */
open class ByteArrayHashLabel(
    entity: LabelEntity,
    @Suppress("UNUSED_PARAMETER") coder: EdgeEncoder<ByteArray>,
    @Suppress("UNUSED_PARAMETER") store: ByteArrayStore,
) : AbstractLabel<ByteArray>(engineOf(entity), entity.toV4())

class ByteArrayIndexedLabel private constructor(
    entity: LabelEntity,
    coder: EdgeEncoder<ByteArray>,
    store: ByteArrayStore,
) : ByteArrayHashLabel(entity, coder, store) {
    companion object {
        fun create(
            entity: LabelEntity,
            coder: EdgeEncoder<ByteArray>,
            store: ByteArrayStore,
        ) = ByteArrayIndexedLabel(entity, coder, store)
    }
}

private fun engineOf(entity: LabelEntity): Graph =
    Graph.create(GraphConfig.Builder().build(), NoWal, NoCdc).also {
        it.engine.definitions.create(Database(entity.name.service), "test").block()
        it.engine.definitions.create(entity.toV4(), "test").block()
    }
