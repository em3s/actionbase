package com.kakao.actionbase.v2.engine.label.hbase

import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.v2.core.code.EdgeEncoder
import com.kakao.actionbase.v2.engine.Graph
import com.kakao.actionbase.v2.engine.entity.LabelEntity
import com.kakao.actionbase.v2.engine.label.AbstractLabel
import legacy.toV4
import reactor.core.publisher.Mono

open class HBaseHashLabel(
    graph: Graph,
    collection: Collection,
) : AbstractLabel<ByteArray>(graph, collection) {
    constructor(
        entity: LabelEntity,
        coder: EdgeEncoder<ByteArray>,
        tables: Mono<Any>,
    ) : this(throw UnsupportedOperationException("compat: no label of $entity on $tables with $coder"), entity.toV4())
}

class HBaseIndexedLabel(
    graph: Graph,
    collection: Collection,
) : HBaseHashLabel(graph, collection)
