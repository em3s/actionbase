package com.kakao.actionbase.engine.context

data class RequestContext(
    val requestId: String,
    val actor: String,
    val includeContext: Boolean = false,
) {
    companion object {
        val DEFAULT = RequestContext("-", "-")
    }
}
