package com.github.piotrszybicki.independentintelijaiplugin.logging

import com.intellij.openapi.diagnostic.Logger
import java.sql.Connection

internal object ModelUsageSchema {
    private val fallback = Logger.getInstance(ModelUsageSchema::class.java)

    private val ADDED_COLUMNS =
        listOf(
            "cost_usd" to "cost_usd DECIMAL(12,6) NULL AFTER cache_hit_rate",
            "response_headers" to "response_headers JSON NULL AFTER response_body",
        )

    private val REQUESTS_SCHEMA =
        """
        CREATE TABLE IF NOT EXISTS ${ModelUsageDatabase.TABLE} (
            request_id         VARCHAR(64)  NOT NULL,
            conversation_id    VARCHAR(191) NOT NULL,
            response_id        VARCHAR(191) NULL,
            started_at         DATETIME(3)  NOT NULL,
            protocol           VARCHAR(64)  NULL,
            model              VARCHAR(191) NULL,
            url                TEXT         NULL,
            status_code        INT          NULL,
            duration_ms        BIGINT       NULL,
            error              TEXT         NULL,
            input_tokens       INT          NULL,
            cache_write_tokens INT          NULL,
            cache_read_tokens  INT          NULL,
            total_input_tokens INT          NULL,
            output_tokens      INT          NULL,
            cache_hit_rate     DOUBLE       NULL,
            cost_usd           DECIMAL(12,6) NULL,
            request_body       JSON         NULL,
            response_body      JSON         NULL,
            response_headers   JSON         NULL,
            PRIMARY KEY (request_id),
            KEY ${ModelUsageDatabase.TABLE}_conversation (conversation_id, started_at),
            KEY ${ModelUsageDatabase.TABLE}_started_at (started_at)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
        """.trimIndent()

    private val TAVILY_SCHEMA =
        """
        CREATE TABLE IF NOT EXISTS ${ModelUsageDatabase.TAVILY_TABLE} (
            id              VARCHAR(36)  NOT NULL,
            conversation_id VARCHAR(191) NOT NULL,
            request_id      VARCHAR(64)  NULL,
            tool_use_id     VARCHAR(191) NULL,
            started_at      DATETIME(3)  NOT NULL,
            query_text      TEXT         NOT NULL,
            search_depth    VARCHAR(32)  NOT NULL,
            max_results     INT          NOT NULL,
            status_code     INT          NULL,
            duration_ms     BIGINT       NOT NULL,
            error           TEXT         NULL,
            response_body   JSON         NULL,
            PRIMARY KEY (id),
            KEY ${ModelUsageDatabase.TAVILY_TABLE}_conversation (conversation_id, started_at),
            KEY ${ModelUsageDatabase.TAVILY_TABLE}_request (request_id, tool_use_id)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
        """.trimIndent()

    private val TOOL_SCHEMA =
        """
        CREATE TABLE IF NOT EXISTS ${ModelUsageDatabase.TOOL_TABLE} (
            id              BIGINT       NOT NULL AUTO_INCREMENT,
            request_id      VARCHAR(64)  NOT NULL,
            conversation_id VARCHAR(191) NOT NULL,
            ordinal         INT          NOT NULL,
            tool_use_id     VARCHAR(191) NULL,
            tool_name       VARCHAR(191) NOT NULL,
            outcome         VARCHAR(32)  NOT NULL,
            finished_at     DATETIME(3)  NOT NULL,
            duration_ms     BIGINT       NULL,
            arguments       JSON         NULL,
            result          MEDIUMTEXT   NULL,
            argument_tokens INT          NULL,
            result_tokens   INT          NULL,
            PRIMARY KEY (id),
            UNIQUE KEY ${ModelUsageDatabase.TOOL_TABLE}_call (request_id, ordinal),
            KEY ${ModelUsageDatabase.TOOL_TABLE}_tool (tool_name, finished_at),
            KEY ${ModelUsageDatabase.TOOL_TABLE}_conversation (conversation_id, finished_at),
            CONSTRAINT ${ModelUsageDatabase.TOOL_TABLE}_request
                FOREIGN KEY (request_id) REFERENCES ${ModelUsageDatabase.TABLE} (request_id) ON DELETE CASCADE
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
        """.trimIndent()

    fun ensure(handle: Connection) {
        handle.createStatement().use { it.execute(REQUESTS_SCHEMA) }
        handle.createStatement().use { it.execute(TOOL_SCHEMA) }
        handle.createStatement().use { it.execute(TAVILY_SCHEMA) }
        addMissingColumns(handle)
    }

    private fun addMissingColumns(handle: Connection) {
        for ((name, definition) in ADDED_COLUMNS) {
            if (hasColumn(handle, ModelUsageDatabase.TABLE, name)) continue
            handle.createStatement().use {
                it.execute("ALTER TABLE ${ModelUsageDatabase.TABLE} ADD COLUMN $definition")
            }
            fallback.info("Added the `$name` column to `${ModelUsageDatabase.TABLE}`")
        }
        when (columnType(handle, ModelUsageDatabase.TAVILY_TABLE, "response_body")) {
            null -> {
                handle.createStatement().use {
                    it.execute("ALTER TABLE ${ModelUsageDatabase.TAVILY_TABLE} ADD COLUMN response_body JSON NULL")
                }
                fallback.info("Added the `response_body` column to `${ModelUsageDatabase.TAVILY_TABLE}`")
            }
            "json" -> Unit
            else -> {
                handle.createStatement().use {
                    it.executeUpdate(
                        "UPDATE ${ModelUsageDatabase.TAVILY_TABLE} SET response_body = JSON_QUOTE(response_body) " +
                            "WHERE response_body IS NOT NULL AND JSON_VALID(response_body) = 0",
                    )
                    it.execute("ALTER TABLE ${ModelUsageDatabase.TAVILY_TABLE} MODIFY COLUMN response_body JSON NULL")
                }
                fallback.info("Converted `${ModelUsageDatabase.TAVILY_TABLE}`.`response_body` to JSON")
            }
        }
    }

    private fun hasColumn(
        handle: Connection,
        table: String,
        column: String,
    ): Boolean = columnType(handle, table, column) != null

    private fun columnType(
        handle: Connection,
        table: String,
        column: String,
    ): String? {
        val sql =
            "SELECT DATA_TYPE FROM information_schema.COLUMNS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?"
        return handle.prepareStatement(sql).use { statement ->
            statement.setString(1, table)
            statement.setString(2, column)
            statement.executeQuery().use { if (it.next()) it.getString(1) else null }
        }
    }
}
