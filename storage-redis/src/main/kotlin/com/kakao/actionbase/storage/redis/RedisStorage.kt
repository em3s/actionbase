package com.kakao.actionbase.storage.redis

import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Schema
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.StorageProvider
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.engine.storage.counter
import io.lettuce.core.RedisClient
import io.lettuce.core.ScriptOutputType
import io.lettuce.core.ScriptOutputType.INTEGER
import io.lettuce.core.ScriptOutputType.MULTI
import io.lettuce.core.api.reactive.RedisReactiveCommands
import io.lettuce.core.codec.ByteArrayCodec
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

class RedisStorageProvider : StorageProvider {
    override val type = "redis"

    override fun open(options: Map<String, String>): Storage =
        RedisStorage(requireNotNull(options["url"]) { "Storage 'redis' needs options.url, such as redis://localhost:6379" })
}

class RedisStorage(
    url: String,
) : Storage {
    private val client = RedisClient.create(url)
    private val redis = client.connect(ByteArrayCodec.INSTANCE).commands(RedisReactiveCommands.factory())

    override fun supports(schema: Schema): Boolean = schema is Schema.ImmutableEdge

    override fun table(name: String): Table = RedisTable(redis, "$name/".toByteArray())

    override fun close() = client.shutdown()
}

class RedisTable(
    private val redis: RedisReactiveCommands<ByteArray, ByteArray>,
    private val prefix: ByteArray,
) : Table {
    override fun get(keys: List<ByteArray>): Mono<List<Row>> =
        Flux
            .fromIterable(keys)
            .flatMapSequential { key -> redis.hget(group(key), key).map { Row(key, it) } }
            .collectList()

    override fun scan(
        start: ByteArray,
        stop: ByteArray,
        limit: Int,
    ): Mono<List<Row>> =
        run<List<ByteArray>>(SCAN, MULTI, listOf(start), "[".toByteArray() + start, "(".toByteArray() + stop, "$limit".toByteArray())
            .single()
            .map { found -> found.chunked(2) { (key, value) -> Row(key, value) } }

    override fun write(writes: List<Write>): Mono<Void> =
        run<Long>(WRITE, INTEGER, writes.map { it.key }, *writes.flatMap(::arguments).toTypedArray()).then()

    override fun putIfAbsent(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = run<Long>(PUT_IF_ABSENT, INTEGER, listOf(key), key, value).single().map { it == 1L }

    override fun deleteIfEquals(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> = run<Long>(DELETE_IF_EQUALS, INTEGER, listOf(key), key, value).single().map { it == 1L }

    private fun arguments(write: Write): List<ByteArray> =
        when (write) {
            is Write.Put -> listOf("put".toByteArray(), write.key, write.value)
            is Write.Delete -> listOf("delete".toByteArray(), write.key, ByteArray(0))
            is Write.Increment -> listOf("increment".toByteArray(), write.key, counter(write.delta))
        }

    private fun <T : Any> run(
        script: String,
        output: ScriptOutputType,
        keys: List<ByteArray>,
        vararg arguments: ByteArray,
    ): Flux<T> = redis.eval(script, output, keys.map(::group).toTypedArray(), *arguments)

    private fun group(key: ByteArray): ByteArray = prefix + key.copyOf(minOf(key.size, GROUP_SIZE))
}

private const val GROUP_SIZE = 4

private const val SCAN = """
local found = {}
for _, key in ipairs(redis.call('ZRANGE', KEYS[1] .. '/keys', ARGV[1], ARGV[2], 'BYLEX', 'LIMIT', 0, ARGV[3])) do
  found[#found + 1] = key
  found[#found + 1] = redis.call('HGET', KEYS[1], key)
end
return found
"""

private const val WRITE = """
for i, rows in ipairs(KEYS) do
  local type, key, value = ARGV[3 * i - 2], ARGV[3 * i - 1], ARGV[3 * i]
  if type == 'delete' then
    redis.call('HDEL', rows, key)
    redis.call('ZREM', rows .. '/keys', key)
  else
    if type == 'increment' then
      local old = redis.call('HGET', rows, key)
      value = struct.pack('>l', struct.unpack('>l', value) + (old and struct.unpack('>l', old) or 0))
    end
    redis.call('HSET', rows, key, value)
    redis.call('ZADD', rows .. '/keys', 0, key)
  end
end
return #KEYS
"""

private const val PUT_IF_ABSENT = """
return redis.call('HSETNX', KEYS[1], ARGV[1], ARGV[2]) == 1 and redis.call('ZADD', KEYS[1] .. '/keys', 0, ARGV[1]) or 0
"""

private const val DELETE_IF_EQUALS = """
return redis.call('HGET', KEYS[1], ARGV[1]) == ARGV[2] and redis.call('HDEL', KEYS[1], ARGV[1]) and redis.call('ZREM', KEYS[1] .. '/keys', ARGV[1]) or 0
"""
