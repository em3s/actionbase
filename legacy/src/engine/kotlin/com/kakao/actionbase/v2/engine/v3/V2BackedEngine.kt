package com.kakao.actionbase.v2.engine.v3

import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.v2.engine.Graph

class V2BackedEngine(
    internal val graph: Graph,
) {
    fun getTableBinding(
        database: String,
        alias: String,
    ): Collection = graph.engine.catalog.collection(database, alias)
}
