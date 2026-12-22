package com.kakao.actionbase.storage.redis

import com.kakao.actionbase.engine.storage.openStorage
import com.kakao.actionbase.test.StorageContract
import org.testcontainers.containers.GenericContainer

class RedisStorageTest : StorageContract(openStorage("redis", mapOf("url" to "redis://${REDIS.host}:${REDIS.firstMappedPort}"))) {
    private companion object {
        val REDIS = GenericContainer("redis:8").withExposedPorts(6379).apply { start() }
    }
}
