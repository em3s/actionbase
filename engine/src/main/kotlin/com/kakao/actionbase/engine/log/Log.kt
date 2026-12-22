package com.kakao.actionbase.engine.log

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL
import com.kakao.actionbase.codec.Operation
import com.kakao.actionbase.engine.Mode
import reactor.core.publisher.Mono
import java.util.ServiceLoader

enum class Status { CREATED, UPDATED, DELETED, IDLE, QUEUED, ERROR }

@JsonInclude(NON_NULL)
data class Record(
    val id: String,
    val time: Long,
    val tenant: String,
    val database: String,
    val collection: String,
    val alias: String? = null,
    val kind: String,
    val operation: Operation,
    val mode: Mode,
    val actor: String,
    val requestId: String,
    val status: Status? = null,
    val before: Any? = null,
    val after: Any? = null,
    @get:JsonIgnore
    val key: String,
)

interface Log : AutoCloseable {
    val enabled: Boolean get() = true

    fun append(records: List<Record>): Mono<Void>

    override fun close() = Unit
}

object NoLog : Log {
    override val enabled = false

    override fun append(records: List<Record>): Mono<Void> = Mono.empty()
}

interface LogProvider {
    val type: String

    fun open(options: Map<String, String>): Log
}

fun openLog(
    type: String,
    options: Map<String, String>,
): Log =
    ServiceLoader.load(LogProvider::class.java).toList().let { providers ->
        if (type == "none") {
            NoLog
        } else {
            requireNotNull(providers.find { it.type == type }) {
                "Log '$type' is not available in this build. Available: ${providers.map { it.type } + "none"}"
            }.open(options)
        }
    }
