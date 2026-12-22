package com.kakao.actionbase.core.codec

import legacy.Names

class XXHash32Wrapper private constructor() {
    companion object {
        @JvmStatic
        val default = XXHash32Wrapper()
    }

    val insertTsHash = stringHash("__InsertTs__")
    val deleteTsHash = stringHash("__DeleteTs__")

    fun stringHash(string: String): Int = Names.code(string)
}
