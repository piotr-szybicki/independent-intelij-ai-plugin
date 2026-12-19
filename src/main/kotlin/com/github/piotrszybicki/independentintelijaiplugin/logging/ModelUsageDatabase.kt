package com.github.piotrszybicki.independentintelijaiplugin.logging

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.openapi.diagnostic.Logger
import java.math.BigDecimal
import java.sql.PreparedStatement
import java.sql.Timestamp
import java.sql.Types
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal fun tavilyResponseJson(body: String): String =
    if (body.isBlank()) {
        JsonPrimitive(body).toString()
    } else {
        runCatching { JsonParser.parseString(body).toString() }.getOrElse { JsonPrimitive(body).toString() }
    }

object ModelUsageDatabase {
    private val fallback = Logger.getInstance(ModelUsageDatabase::class.java)
    private val db = ModelUsageConnection()
    private val unpricedWarned = ConcurrentHashMap.newKeySet<String>()

    const val TABLE = "model_requests"
    const val TOOL_TABLE = "model_tool_calls"
    const val TAVILY_TABLE = "tavily_requests"

    private const val UNASSIGNED = "unassigned"
    private const val MAX_RESULT_CHARS = 1_000_000

    fun recordRequest(
        conversationId: String,
        requestId: String,
        protocol: String,
        url: String,
        model: String,
        body: String,
    ) {
        val document = asJson(body)
        db.submit(
            """
            INSERT INTO $TABLE (request_id, conversation_id, started_at, protocol, url, model, request_body)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                conversation_id = ?, protocol = ?, url = ?, model = ?, request_body = ?
            """.trimIndent(),
        ) { startedAt ->
            setString(1, requestId)
            setString(2, conversationId.ifBlank { UNASSIGNED })
            setTimestamp(3, startedAt)
            setString(4, protocol)
            setString(5, url)
            setString(6, model)
            setString(7, document)
            setString(8, conversationId.ifBlank { UNASSIGNED })
            setString(9, protocol)
            setString(10, url)
            setString(11, model)
            setString(12, document)
        }
    }

    fun recordResponse(
        conversationId: String,
        requestId: String,
        responseId: String,
        statusCode: Int,
        durationMillis: Long,
        body: String,
        headers: Map<String, List<String>>,
    ) {
        val document = asJson(body)
        val headersJson = Gson().toJson(headers)
        db.submit(
            """
            INSERT INTO $TABLE (
                request_id, conversation_id, started_at, response_id, status_code, duration_ms, response_body, response_headers
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                response_id = ?, status_code = ?, duration_ms = ?, response_body = ?, response_headers = ?
            """.trimIndent(),
        ) { startedAt ->
            setString(1, requestId)
            setString(2, conversationId.ifBlank { UNASSIGNED })
            setTimestamp(3, startedAt)
            setString(4, responseId.takeIf { it.isNotBlank() })
            setInt(5, statusCode)
            setLong(6, durationMillis)
            setString(7, document)
            setString(8, headersJson)
            setString(9, responseId.takeIf { it.isNotBlank() })
            setInt(10, statusCode)
            setLong(11, durationMillis)
            setString(12, document)
            setString(13, headersJson)
        }
    }

    fun recordFailure(
        conversationId: String,
        requestId: String,
        durationMillis: Long,
        error: String,
    ) {
        db.submit(
            """
            INSERT INTO $TABLE (request_id, conversation_id, started_at, duration_ms, error)
            VALUES (?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE duration_ms = ?, error = ?
            """.trimIndent(),
        ) { startedAt ->
            setString(1, requestId)
            setString(2, conversationId.ifBlank { UNASSIGNED })
            setTimestamp(3, startedAt)
            setLong(4, durationMillis)
            setString(5, error)
            setLong(6, durationMillis)
            setString(7, error)
        }
    }

    fun recordUsage(
        conversationId: String,
        requestId: String,
        model: String,
        inputTokens: Int,
        cacheWriteTokens: Int,
        cacheReadTokens: Int,
        outputTokens: Int,
    ) {
        val total = inputTokens + cacheWriteTokens + cacheReadTokens
        val hitRate = if (total > 0) cacheReadTokens.toDouble() / total else null
        val cost = ModelPricing.costUsd(model, inputTokens, cacheWriteTokens, cacheReadTokens, outputTokens)
        if (cost == null) reportUnpriced(model)

        db.submit(
            """
            INSERT INTO $TABLE (
                request_id, conversation_id, started_at,
                input_tokens, cache_write_tokens, cache_read_tokens,
                total_input_tokens, output_tokens, cache_hit_rate, cost_usd
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                input_tokens = ?, cache_write_tokens = ?, cache_read_tokens = ?,
                total_input_tokens = ?, output_tokens = ?, cache_hit_rate = ?, cost_usd = ?
            """.trimIndent(),
        ) { startedAt ->
            setString(1, requestId)
            setString(2, conversationId.ifBlank { UNASSIGNED })
            setTimestamp(3, startedAt)
            setInt(4, inputTokens)
            setInt(5, cacheWriteTokens)
            setInt(6, cacheReadTokens)
            setInt(7, total)
            setInt(8, outputTokens)
            setDoubleOrNull(9, hitRate)
            setDecimalOrNull(10, cost)
            setInt(11, inputTokens)
            setInt(12, cacheWriteTokens)
            setInt(13, cacheReadTokens)
            setInt(14, total)
            setInt(15, outputTokens)
            setDoubleOrNull(16, hitRate)
            setDecimalOrNull(17, cost)
        }
    }

    fun recordTavilyCall(
        context: ToolExecutionContext,
        query: String,
        status: Int?,
        durationMillis: Long,
        error: String?,
        responseBody: String?,
    ) {
        val startedAt = Timestamp.from(Instant.now().minusMillis(durationMillis))
        val id = UUID.randomUUID().toString()
        db.submit(
            """
            INSERT INTO $TAVILY_TABLE (
                id, conversation_id, request_id, tool_use_id, started_at, query_text,
                search_depth, max_results, status_code, duration_ms, error, response_body
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE id = id
            """.trimIndent(),
        ) { _ ->
            setString(1, id)
            setString(2, context.conversationId.ifBlank { UNASSIGNED })
            setString(3, context.requestId.takeIf { it.isNotBlank() })
            setString(4, context.toolUseId.takeIf { it.isNotBlank() })
            setTimestamp(5, startedAt)
            setString(6, query)
            setString(7, "basic")
            setInt(8, 5)
            if (status == null) setNull(9, Types.INTEGER) else setInt(9, status)
            setLong(10, durationMillis)
            setString(11, error)
            setString(12, responseBody?.let { tavilyResponseJson(truncated(it)) })
        }
    }

    fun recordToolCall(record: ToolCallRecord) {
        if (record.requestId.isBlank()) return
        val document = asJson(record.arguments)
        val stored = truncated(record.result)
        db.submit(
            """
            INSERT INTO $TOOL_TABLE (
                request_id, conversation_id, ordinal, tool_use_id, tool_name, outcome,
                finished_at, duration_ms, arguments, result, argument_tokens, result_tokens
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                tool_use_id = ?, tool_name = ?, outcome = ?, finished_at = ?, duration_ms = ?,
                arguments = ?, result = ?, argument_tokens = ?, result_tokens = ?
            """.trimIndent(),
        ) { finishedAt ->
            val toolUseId = record.toolUseId.takeIf { it.isNotBlank() }
            setString(1, record.requestId)
            setString(2, record.conversationId.ifBlank { UNASSIGNED })
            setInt(3, record.ordinal)
            setString(4, toolUseId)
            setString(5, record.toolName)
            setString(6, record.outcome)
            setTimestamp(7, finishedAt)
            setLong(8, record.durationMillis)
            setString(9, document)
            setString(10, stored)
            setInt(11, record.argumentTokens)
            setInt(12, record.resultTokens)
            setString(13, toolUseId)
            setString(14, record.toolName)
            setString(15, record.outcome)
            setTimestamp(16, finishedAt)
            setLong(17, record.durationMillis)
            setString(18, document)
            setString(19, stored)
            setInt(20, record.argumentTokens)
            setInt(21, record.resultTokens)
        }
    }

    fun test(url: String): String {
        val target = runCatching { db.prepareUrl(url) }.getOrElse { return "Bad URL: ${it.message}" }
        if (target.isEmpty()) return "No database URL is configured."

        return try {
            db.openWithSchema(target).use { handle ->
                val server = handle.metaData.databaseProductVersion
                val database = handle.catalog ?: JdbcUrl.parse(target).database
                val (rows, spent) =
                    handle.createStatement().use { statement ->
                        statement.executeQuery("SELECT COUNT(*), COALESCE(SUM(cost_usd), 0) FROM $TABLE").use {
                            if (it.next()) it.getLong(1) to it.getBigDecimal(2) else 0L to BigDecimal.ZERO
                        }
                    }
                val toolCalls =
                    handle.createStatement().use { statement ->
                        statement.executeQuery("SELECT COUNT(*) FROM $TOOL_TABLE").use {
                            if (it.next()) it.getLong(1) else 0L
                        }
                    }
                db.resetBackoff()
                "Connected to MySQL $server.\n" +
                    "Database `$database`, table `$TABLE` holds $rows row(s), " +
                    "${ModelPricing.format(spent)} of recorded cost.\n" +
                    "Table `$TOOL_TABLE` holds $toolCalls tool call(s)."
            }
        } catch (e: Exception) {
            "Could not connect: ${e.message}"
        }
    }

    fun close() = db.closeQuietly()

    private fun reportUnpriced(model: String) {
        if (!unpricedWarned.add(model)) return
        fallback.info(
            "No price is configured for '$model', so its rows record no cost and no figure is shown " +
                "in the chat. Priced models: ${ModelPricing.pricedModels().joinToString(", ")}",
        )
    }

    private fun truncated(result: String): String =
        if (result.length <= MAX_RESULT_CHARS) {
            result
        } else {
            result.take(MAX_RESULT_CHARS) +
                "\n\n[... truncated: ${result.length - MAX_RESULT_CHARS} more characters were not recorded]"
        }

    private fun asJson(body: String): String =
        runCatching { JsonParser.parseString(body) }.getOrNull()?.takeIf { !it.isJsonNull }?.toString()
            ?: JsonPrimitive(body).toString()

    private fun PreparedStatement.setDoubleOrNull(
        index: Int,
        value: Double?,
    ) {
        if (value == null) setNull(index, Types.DOUBLE) else setDouble(index, value)
    }

    private fun PreparedStatement.setDecimalOrNull(
        index: Int,
        value: BigDecimal?,
    ) {
        if (value == null) setNull(index, Types.DECIMAL) else setBigDecimal(index, value)
    }
}
