package com.kakao.actionbase.storage.redis

import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.countOf
import com.kakao.actionbase.engine.storage.openStorage
import com.kakao.actionbase.test.StorageContract
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.testcontainers.containers.GenericContainer
import reactor.util.retry.Retry
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class RedisStorageTest : StorageContract(openStorage("redis", mapOf("url" to URL))) {
    @Test
    fun `a counter is exact over the whole range of a long`() {
        openStorage("redis", mapOf("url" to URL)).use { storage ->
            val table = storage.table("exact")
            val deltas = listOf(9007199254740993, 1, -3, Long.MAX_VALUE - 9007199254740991, -Long.MAX_VALUE, -1)
            val counts =
                deltas.map { delta ->
                    table.write(listOf(Write.Increment(LIKES, delta))).block()
                    countOf(
                        table
                            .get(listOf(LIKES))
                            .block()!!
                            .single()
                            .value,
                    )
                }
            assertEquals(listOf(9007199254740993, 9007199254740994, 9007199254740991, Long.MAX_VALUE, 0, -1), counts)
        }
    }

    @Test
    fun `a write that lost its reply fails and is not sent again`() {
        LossyProxy(REDIS.host, REDIS.firstMappedPort).use { proxy ->
            openStorage("redis", mapOf("url" to "redis://127.0.0.1:${proxy.port}")).use { storage ->
                val table = storage.table("lossy")
                val increment = table.write(listOf(Write.Increment(LIKES, 1)))
                increment.block()
                proxy.loseNextReply()
                val failed = runCatching { increment.block(Duration.ofSeconds(10)) }.isFailure
                val count =
                    openStorage("redis", mapOf("url" to URL)).use {
                        countOf(
                            it
                                .table("lossy")
                                .get(listOf(LIKES))
                                .block()!!
                                .single()
                                .value,
                        )
                    }
                assertEquals(true to 2L, failed to count)
                val recovered = table.get(listOf(LIKES)).retryWhen(Retry.fixedDelay(50, Duration.ofMillis(100)))
                assertEquals(2L, countOf(recovered.block()!!.single().value))
            }
        }
    }

    private class LossyProxy(
        host: String,
        redisPort: Int,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val lossy = AtomicBoolean()
        val port = server.localPort

        init {
            thread(isDaemon = true) {
                try {
                    while (true) {
                        val client = server.accept()
                        val redis = Socket(host, redisPort)
                        relay(client, redis) { false }
                        relay(redis, client) { lossy.getAndSet(false) }
                    }
                } catch (_: IOException) {
                }
            }
        }

        fun loseNextReply() = lossy.set(true)

        override fun close() = server.close()

        private fun relay(
            from: Socket,
            to: Socket,
            lose: () -> Boolean,
        ) = thread(isDaemon = true) {
            try {
                val buffer = ByteArray(8192)
                generateSequence { from.getInputStream().read(buffer).takeIf { it >= 0 && !lose() } }
                    .forEach { to.getOutputStream().write(buffer, 0, it) }
            } catch (_: IOException) {
            } finally {
                from.close()
                to.close()
            }
        }
    }

    private companion object {
        val REDIS = GenericContainer("redis:8").withExposedPorts(6379).apply { start() }
        val URL = "redis://${REDIS.host}:${REDIS.firstMappedPort}"
        val LIKES = "likes".toByteArray()
    }
}
