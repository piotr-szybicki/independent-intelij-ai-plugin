package com.github.piotrszybicki.independentintelijaiplugin.logging

import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.ProjectManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.mysql.cj.jdbc.Driver
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.Timestamp
import java.time.Instant
import java.util.Properties

internal class ModelUsageConnection {
    private val fallback = Logger.getInstance(ModelUsageConnection::class.java)
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("AI plugin usage log", 1)
    private val driver by lazy { Driver() }

    private var connection: Connection? = null
    private var connectedTo: String = ""
    private var nextAttemptAt = 0L
    private var dropped = 0

    @Volatile
    private var badUrlWarned = ""

    fun submit(
        sql: String,
        bind: PreparedStatement.(Timestamp) -> Unit,
    ) {
        val target = configuredUrl()
        if (target.isEmpty()) return
        val startedAt = Timestamp.from(Instant.now())
        executor.execute { runWrite(target, sql, startedAt, bind) }
    }

    fun openWithSchema(target: String): Connection {
        val parsed = JdbcUrl.parse(target)

        if (parsed.database.isNotEmpty()) {
            open(parsed.serverUrl).use { server ->
                server.createStatement().use {
                    it.execute(
                        "CREATE DATABASE IF NOT EXISTS `${parsed.database}` " +
                            "DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci",
                    )
                }
            }
        }

        val opened = open(target)
        try {
            ModelUsageSchema.ensure(opened)
        } catch (e: Exception) {
            runCatching { opened.close() }
            throw e
        }
        return opened
    }

    fun prepareUrl(url: String): String = JdbcUrl.prepare(url, TIMEOUTS)

    @Synchronized
    fun resetBackoff() {
        nextAttemptAt = 0
        dropped = 0
    }

    @Synchronized
    fun closeQuietly() {
        runCatching { connection?.close() }
        connection = null
        connectedTo = ""
    }

    @Synchronized
    private fun runWrite(
        target: String,
        sql: String,
        startedAt: Timestamp,
        bind: PreparedStatement.(Timestamp) -> Unit,
    ) {
        if (System.currentTimeMillis() < nextAttemptAt) {
            dropped++
            return
        }
        runCatching { execute(target, sql, startedAt, bind) }
            .recoverCatching {
                closeQuietly()
                execute(target, sql, startedAt, bind)
            }.onSuccess {
                if (dropped > 0) {
                    fallback.info("Usage logging recovered; $dropped row(s) were dropped while $target was unreachable")
                    dropped = 0
                }
                nextAttemptAt = 0
            }.onFailure {
                closeQuietly()
                if (nextAttemptAt == 0L) {
                    fallback.warn(
                        "Could not write usage rows to $target; retrying in ${RETRY_INTERVAL_MILLIS / 1000}s",
                        it,
                    )
                }
                nextAttemptAt = System.currentTimeMillis() + RETRY_INTERVAL_MILLIS
                dropped++
            }
    }

    private fun execute(
        target: String,
        sql: String,
        startedAt: Timestamp,
        bind: PreparedStatement.(Timestamp) -> Unit,
    ) {
        val handle = connect(target)
        handle.prepareStatement(sql).use {
            it.bind(startedAt)
            it.executeUpdate()
        }
    }

    private fun connect(target: String): Connection {
        val existing = connection
        if (existing != null && connectedTo == target && runCatching { existing.isValid(2) }.getOrDefault(false)) {
            return existing
        }
        closeQuietly()

        val opened = openWithSchema(target)
        connection = opened
        connectedTo = target
        return opened
    }

    private fun open(url: String): Connection =
        driver.connect(url, Properties())
            ?: error("the MySQL driver does not recognise this URL")

    private fun configuredUrl(): String =
        runCatching {
            val project = ProjectManager.getInstance().openProjects.firstOrNull() ?: return@runCatching ""
            val loaded = AgentConfigurations.getInstance(project).usageDatabase()
            loaded.error?.let { return@runCatching complain(it) }
            if (!loaded.database.isActive) return@runCatching ""
            try {
                JdbcUrl.prepare(loaded.database.url, TIMEOUTS)
            } catch (e: Exception) {
                complain("the usage database URL cannot be used: ${e.message}")
            }
        }.getOrDefault("")

    private fun complain(reason: String): String {
        if (badUrlWarned != reason) {
            badUrlWarned = reason
            fallback.warn("Nothing is being recorded to the usage database: $reason")
        }
        return ""
    }

    private companion object {
        const val RETRY_INTERVAL_MILLIS = 30_000L
        val TIMEOUTS = mapOf("connectTimeout" to "5000", "socketTimeout" to "10000")
    }
}
