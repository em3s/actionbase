package com.kakao.actionbase.hbase

import org.apache.hadoop.hbase.HBaseConfiguration
import org.apache.hadoop.hbase.client.AsyncConnection
import org.apache.hadoop.hbase.client.ConnectionFactory
import org.apache.hadoop.security.UserGroupInformation

fun connect(options: Map<String, String>): AsyncConnection {
    val secure = if ("principal" in options) kerberos(options) else emptyMap()
    val overrides = options.filterKeys { it.startsWith("hbase.") || it.startsWith("hadoop.") }
    val config = HBaseConfiguration.create()
    (TIMEOUTS + secure + overrides).forEach(config::set)
    UserGroupInformation.setConfiguration(config)
    return ConnectionFactory.createAsyncConnection(config).join()
}

private val TIMEOUTS =
    mapOf(
        "hbase.client.operation.timeout" to "10000",
        "hbase.client.scanner.timeout.period" to "10000",
    )

private fun kerberos(options: Map<String, String>): Map<String, String> {
    val server = "hbase/_HOST@${options.required("kerberos.realm")}"
    options["krb5ConfPath"]?.let { System.setProperty("java.security.krb5.conf", it) }
    return mapOf(
        "hadoop.security.authentication" to "kerberos",
        "hbase.security.authentication" to "kerberos",
        "hbase.master.kerberos.principal" to server,
        "hbase.regionserver.kerberos.principal" to server,
        "hbase.client.keytab.principal" to options.required("principal"),
        "hbase.client.keytab.file" to options.required("keytabPath"),
    )
}

internal fun Map<String, String>.required(name: String): String = requireNotNull(this[name]) { "HBase needs the option '$name'" }
