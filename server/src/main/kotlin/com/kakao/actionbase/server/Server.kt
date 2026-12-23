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
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

enum class Role { ALL, DATA, CONTROL }

@ConfigurationProperties("actionbase")
data class Settings(
    val tenant: String = "actionbase",
    val role: Role = Role.ALL,
    val storage: Storage,
    val wal: Log = Log(),
    val cdc: Log = Log(),
    val async: Log? = null,
    val refreshEvery: Duration = Duration.ofMinutes(1),
) {
    data class Storage(
        val type: String,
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
            val wal = openLog(settings.wal.type, settings.wal.options)
            Engine(
                storage = storage,
                wal = wal,
                cdc = openLog(settings.cdc.type, settings.cdc.options),
                async = settings.async?.let { openLog(it.type, it.options) } ?: wal,
                tenant = settings.tenant,
                refreshEvery = settings.refreshEvery,
            )
        }

    @Bean
    fun jsonMapper(): JsonMapper = json.rebuild().disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).build()
}

fun main(args: Array<String>) {
    runApplication<Server>(*args)
}
