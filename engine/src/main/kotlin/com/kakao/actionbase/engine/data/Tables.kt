package com.kakao.actionbase.engine.data

import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.Table

class Tables(
    private val storage: Storage,
    private val defaultTable: String,
) {
    fun of(collection: Collection): Table = storage.table(collection.storage ?: defaultTable)
}
