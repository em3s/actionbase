package com.kakao.actionbase.server

import com.kakao.actionbase.engine.Engine
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.openLog
import com.kakao.actionbase.engine.storage.openStorage
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

enum class Role { ALL, DATA, CONTROL }

@ConfigurationProperties("actionbase")
data class Settings(
    val role: Role = Role.ALL,
    val storage: Storage,
    val wal: Log = Log(),
    val cdc: Log = Log(),
    val refreshEvery: Duration = Duration.ofSeconds(10),
) {
    data class Storage(
        val type: String,
        val defaultTable: String = "actionbase.data",
        val systemTable: String = "actionbase.system",
        val options: Map<String, String> = emptyMap(),
    )

    data class Log(
        val type: String = "none",
        val options: Map<String, String> = emptyMap(),
    )
}

@SpringBootApplication
@ConfigurationPropertiesScan
class Server {
    @Bean
    fun engine(settings: Settings): Engine =
        openStorage(settings.storage.type, settings.storage.options).let { storage ->
            require(storage.shared || settings.role == Role.ALL) {
                "Storage '${settings.storage.type}' allows a single server, so actionbase.role must be all"
            }
            Engine(
                storage = storage,
                wal = openLog(settings.wal.type, settings.wal.options),
                cdc = openLog(settings.cdc.type, settings.cdc.options),
                defaultTable = settings.storage.defaultTable,
                systemTable = settings.storage.systemTable,
                refreshEvery = settings.refreshEvery,
            )
        }

    @Bean
    fun jsonMapper(): JsonMapper = json
}

fun main(args: Array<String>) {
    runApplication<Server>(*args)
}
