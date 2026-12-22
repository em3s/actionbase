package com.kakao.actionbase.test

import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.Table
import com.kakao.actionbase.engine.storage.countOf
import org.junit.jupiter.api.Assertions.assertEquals
import reactor.core.publisher.Flux
import java.util.UUID

abstract class StorageContract(
    private val storage: Storage,
) {
    private val name = "contract.t${UUID.randomUUID().toString().replace("-", "")}"

    @ObjectSourceParameterizedTest
    @ObjectSource(file = "storage-contract.yaml")
    fun `every storage gives the same answer to the same operation`(
        given: List<Step>,
        `when`: Step,
        then: Any,
    ) = table()
        .also { table -> given.forEach { table.run(it) } }
        .run(`when`)
        .shouldBe(then)

    data class Step(
        val put: Map<String, String>? = null,
        val delete: String? = null,
        val increment: Map<String, Long>? = null,
        val get: List<String>? = null,
        val count: String? = null,
        val scan: Scan? = null,
        val putIfAbsent: Map<String, String>? = null,
        val deleteIfEquals: Map<String, String>? = null,
        val atOnce: Int = 1,
    )

    data class Scan(
        val start: String,
        val stop: String,
        val limit: Int = 100,
    )

    private fun table(): Table = "$name${System.nanoTime()}".let { storage.create(it).block().run { storage.table(it) } }

    private fun Table.run(step: Step): Any =
        if (step.atOnce > 1) {
            Flux
                .range(0, step.atOnce)
                .flatMap({ reply(step) }, step.atOnce)
                .collectList()
                .block()!!
        } else {
            reply(step).block()!!
        }

    private fun Table.reply(step: Step) =
        when {
            step.get != null -> {
                get(step.get.map { it.toByteArray() }).map(::text)
            }

            step.count != null -> {
                get(listOf(step.count.toByteArray())).map { countOf(it.single().value) }
            }

            step.scan != null -> {
                scan(step.scan.start.toByteArray(), step.scan.stop.toByteArray(), step.scan.limit).map(::text)
            }

            step.putIfAbsent != null -> {
                step.putIfAbsent.entries
                    .single()
                    .let { putIfAbsent(it.key.toByteArray(), it.value.toByteArray()) }
            }

            step.deleteIfEquals != null -> {
                step.deleteIfEquals.entries.single().let {
                    deleteIfEquals(
                        it.key.toByteArray(),
                        it.value.toByteArray(),
                    )
                }
            }

            else -> {
                write(writes(step)).thenReturn("written")
            }
        }

    private fun writes(step: Step): List<Write> =
        step.put.orEmpty().map { Write.Put(it.key.toByteArray(), it.value.toByteArray()) } +
            listOfNotNull(step.delete?.let { Write.Delete(it.toByteArray()) }) +
            step.increment.orEmpty().map { Write.Increment(it.key.toByteArray(), it.value) }

    private fun text(rows: List<Row>): Map<String, String> = rows.associate { String(it.key) to String(it.value) }

    private fun Any.shouldBe(expected: Any) = assertEquals(yaml.writeValueAsString(expected), yaml.writeValueAsString(this))
}
