package com.kakao.actionbase.log.s2

import com.kakao.actionbase.codec.hash
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.LogProvider
import com.kakao.actionbase.engine.log.Record
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration

class S2LogProvider : LogProvider {
    override val type = "s2"

    override fun open(options: Map<String, String>): Log =
        listOf("url", "basin", "streams", "token")
            .map { requireNotNull(options[it]) { "The s2 log needs a '$it' option" } }
            .let { (url, basin, streams, token) -> S2Log(url, basin, streams.split(",").map(String::trim), token) }
}

private class S2Log(
    private val url: String,
    private val basin: String,
    private val streams: List<String>,
    private val token: String,
) : Log {
    private val client = HttpClient.newHttpClient()

    override fun append(records: List<Record>): Mono<Void> =
        Flux
            .fromIterable(records.groupBy(::streamOf, json::writeValueAsString).entries)
            .flatMap { (stream, bodies) -> Flux.fromIterable(batches(bodies)).concatMap { post(stream, it.bodies) } }
            .then()

    override fun close() = client.close()

    private fun streamOf(record: Record): String = streams[Math.floorMod(hash(record.key), streams.size)]

    private fun batches(bodies: List<String>): List<Batch> =
        bodies.fold(listOf(Batch())) { batches, body ->
            if (batches.last().fits(body)) batches.dropLast(1) + (batches.last() + body) else batches + (Batch() + body)
        }

    private fun post(
        stream: String,
        bodies: List<String>,
    ): Mono<Void> =
        Mono
            .fromFuture { client.sendAsync(request(stream, bodies), BodyHandlers.ofString()) }
            .doOnNext { check(it.statusCode() == 200) { "S2 append to '$stream' failed: ${it.statusCode()} ${it.body()}" } }
            .then()

    private fun request(
        stream: String,
        bodies: List<String>,
    ): HttpRequest =
        HttpRequest
            .newBuilder(URI.create("$url/v1/streams/${URLEncoder.encode(stream, Charsets.UTF_8)}/records"))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer $token")
            .header("S2-Basin", basin)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(json.writeValueAsString(mapOf("records" to bodies.map { mapOf("body" to it) }))))
            .build()

    private data class Batch(
        val bodies: List<String> = emptyList(),
        val bytes: Int = 0,
    ) {
        fun fits(body: String): Boolean = bodies.size < MAX_RECORDS && bytes + metered(body) <= MAX_BYTES

        operator fun plus(body: String): Batch = Batch(bodies + body, bytes + metered(body))

        private fun metered(body: String): Int = RECORD_OVERHEAD + body.toByteArray().size
    }

    private companion object {
        const val MAX_RECORDS = 1000
        const val MAX_BYTES = 1024 * 1024
        const val RECORD_OVERHEAD = 8
    }
}
