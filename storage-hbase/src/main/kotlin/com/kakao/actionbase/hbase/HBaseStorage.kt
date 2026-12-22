package com.kakao.actionbase.hbase

import com.kakao.actionbase.codec.Row
import com.kakao.actionbase.codec.Write
import com.kakao.actionbase.engine.storage.Storage
import com.kakao.actionbase.engine.storage.StorageProvider
import com.kakao.actionbase.engine.storage.Table
import org.apache.hadoop.hbase.NamespaceDescriptor
import org.apache.hadoop.hbase.NamespaceExistException
import org.apache.hadoop.hbase.NamespaceNotFoundException
import org.apache.hadoop.hbase.TableExistsException
import org.apache.hadoop.hbase.TableName
import org.apache.hadoop.hbase.client.AsyncTable
import org.apache.hadoop.hbase.client.CheckAndMutate
import org.apache.hadoop.hbase.client.ColumnFamilyDescriptorBuilder
import org.apache.hadoop.hbase.client.Delete
import org.apache.hadoop.hbase.client.Get
import org.apache.hadoop.hbase.client.Increment
import org.apache.hadoop.hbase.client.Mutation
import org.apache.hadoop.hbase.client.Put
import org.apache.hadoop.hbase.client.Result
import org.apache.hadoop.hbase.client.Scan
import org.apache.hadoop.hbase.client.TableDescriptor
import org.apache.hadoop.hbase.client.TableDescriptorBuilder
import org.apache.hadoop.hbase.io.compress.Compression
import org.apache.hadoop.hbase.io.encoding.DataBlockEncoding
import reactor.core.publisher.Mono

class HBaseStorageProvider : StorageProvider {
    override val type = "hbase"

    override fun open(options: Map<String, String>): Storage = HBaseStorage(options)
}

class HBaseStorage(
    options: Map<String, String>,
) : Storage {
    private val connection = connect(options)
    private val admin = connection.admin
    private val compression = Compression.Algorithm.valueOf(options["compression"] ?: "LZ4")

    override fun table(name: String): Table = HBaseTable(connection.getTable(nameOf(name)))

    override fun create(table: String): Mono<Void> {
        val name = nameOf(table)
        val createTable = Mono.fromFuture { admin.createTable(descriptor(name), SPLITS) }
        val createNamespace =
            Mono
                .fromFuture { admin.createNamespace(NamespaceDescriptor.create(name.namespaceAsString).build()) }
                .onErrorResume(NamespaceExistException::class.java) { Mono.empty() }
        return Mono
            .fromFuture { admin.tableExists(name) }
            .filter { exists -> !exists }
            .flatMap { createTable.onErrorResume(NamespaceNotFoundException::class.java) { createNamespace.then(createTable) } }
            .onErrorResume(TableExistsException::class.java) { Mono.empty() }
    }

    override fun close() = connection.close()

    private fun descriptor(name: TableName): TableDescriptor =
        TableDescriptorBuilder
            .newBuilder(name)
            .setColumnFamily(
                ColumnFamilyDescriptorBuilder
                    .newBuilder(FAMILY)
                    .setDataBlockEncoding(DataBlockEncoding.FAST_DIFF)
                    .setCompressionType(compression)
                    .build(),
            ).build()
}

private class HBaseTable(
    private val table: AsyncTable<*>,
) : Table {
    override fun get(keys: List<ByteArray>): Mono<List<Row>> = Mono.fromFuture { table.getAll(keys.map(::Get)) }.map(::rows)

    override fun scan(
        start: ByteArray,
        stop: ByteArray,
        limit: Int,
    ): Mono<List<Row>> = Mono.fromFuture { table.scanAll(Scan().withStartRow(start).withStopRow(stop).setLimit(limit)) }.map(::rows)

    override fun write(writes: List<Write>): Mono<Void> = Mono.fromFuture { table.batchAll<Any?>(writes.map(::mutation)) }.then()

    override fun putIfAbsent(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> =
        Mono
            .fromFuture { table.checkAndMutate(CheckAndMutate.newBuilder(key).ifNotExists(FAMILY, QUALIFIER).build(put(key, value))) }
            .filter { it.isSuccess }
            .flatMap { get(listOf(key)) }
            .map { rows -> rows.any { it.value.contentEquals(value) } }
            .defaultIfEmpty(false)

    override fun deleteIfEquals(
        key: ByteArray,
        value: ByteArray,
    ): Mono<Boolean> =
        Mono
            .fromFuture { table.checkAndMutate(CheckAndMutate.newBuilder(key).ifEquals(FAMILY, QUALIFIER, value).build(Delete(key))) }
            .map { it.isSuccess }
}

private fun rows(results: List<Result>): List<Row> = results.filterNot { it.isEmpty }.map { Row(it.row, it.getValue(FAMILY, QUALIFIER)) }

private fun mutation(write: Write): Mutation =
    when (write) {
        is Write.Put -> put(write.key, write.value)
        is Write.Delete -> Delete(write.key)
        is Write.Increment -> Increment(write.key).addColumn(FAMILY, QUALIFIER, write.delta)
    }

private fun put(
    key: ByteArray,
    value: ByteArray,
): Put = Put(key).addColumn(FAMILY, QUALIFIER, value)

private fun nameOf(table: String): TableName = TableName.valueOf(table.substringBefore("."), table.substringAfter("."))

private val FAMILY = "f".toByteArray()
private val QUALIFIER = "e".toByteArray()
private val SPLITS = Array(31) { byteArrayOf(((it + 1) * 8).toByte()) }
