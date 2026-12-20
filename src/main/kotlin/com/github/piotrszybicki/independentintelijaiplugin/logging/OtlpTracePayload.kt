package com.github.piotrszybicki.independentintelijaiplugin.logging

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.security.MessageDigest
import java.security.SecureRandom

internal object OtlpTracePayload {
    const val SPAN_KIND_INTERNAL = 1
    const val SPAN_KIND_CLIENT = 3

    const val STATUS_CODE_UNSET = 0
    const val STATUS_CODE_OK = 1
    const val STATUS_CODE_ERROR = 2

    private const val SCOPE_NAME = "independent-ai-plugin"
    private const val TRACE_ID_BYTES = 16
    private const val SPAN_ID_BYTES = 8
    private const val NANOS_PER_MILLI = 1_000_000L

    private val random = SecureRandom()

    fun traceIdFrom(seed: String): String = hashHex(seed, TRACE_ID_BYTES)

    fun spanIdFrom(seed: String): String = hashHex(seed, SPAN_ID_BYTES)

    fun randomSpanId(): String {
        val bytes = ByteArray(SPAN_ID_BYTES)
        random.nextBytes(bytes)
        if (bytes.all { it == 0.toByte() }) bytes[0] = 1
        return toHex(bytes)
    }

    fun millisToNanos(millis: Long): Long = millis * NANOS_PER_MILLI

    fun exportRequest(
        serviceName: String,
        spans: List<OtlpSpan>,
    ): String {
        val grouped =
            if (spans.isEmpty()) {
                mapOf(serviceName to emptyList())
            } else {
                spans.groupBy { it.serviceName?.takeIf(String::isNotBlank) ?: serviceName }
            }

        val resourceSpans =
            JsonArray().apply {
                grouped.forEach { (svc, svcSpans) ->
                    val resourceAttributes =
                        JsonArray().apply {
                            add(attribute("service.name", svc))
                        }
                    val spanArray =
                        JsonArray().apply {
                            svcSpans.forEach { add(encodeSpan(it)) }
                        }
                    val scopeSpan =
                        JsonObject().apply {
                            add("scope", JsonObject().apply { addProperty("name", SCOPE_NAME) })
                            add("spans", spanArray)
                        }
                    add(
                        JsonObject().apply {
                            add("resource", JsonObject().apply { add("attributes", resourceAttributes) })
                            add("scopeSpans", JsonArray().apply { add(scopeSpan) })
                        },
                    )
                }
            }

        return JsonObject().apply { add("resourceSpans", resourceSpans) }.toString()
    }

    fun emptyExportRequest(serviceName: String): String = exportRequest(serviceName, emptyList())

    private fun encodeSpan(span: OtlpSpan): JsonObject =
        JsonObject().apply {
            addProperty("traceId", span.traceId)
            addProperty("spanId", span.spanId)
            if (span.parentSpanId.isNotBlank()) {
                addProperty("parentSpanId", span.parentSpanId)
            }
            addProperty("name", span.name)
            addProperty("kind", span.kind)
            addProperty("startTimeUnixNano", span.startTimeUnixNano.toString())
            addProperty("endTimeUnixNano", maxOf(span.endTimeUnixNano, span.startTimeUnixNano).toString())
            add(
                "attributes",
                JsonArray().apply {
                    span.attributes.forEach { (key, value) ->
                        if (value != null) add(attribute(key, value))
                    }
                },
            )
            add(
                "status",
                JsonObject().apply {
                    addProperty("code", span.statusCode)
                    if (span.statusMessage.isNotBlank()) {
                        addProperty("message", span.statusMessage)
                    }
                },
            )
        }

    private fun attribute(
        key: String,
        value: Any,
    ): JsonObject =
        JsonObject().apply {
            addProperty("key", key)
            add("value", encodeValue(value))
        }

    private fun encodeValue(value: Any): JsonObject =
        JsonObject().apply {
            when (value) {
                is Boolean -> addProperty("boolValue", value)
                is Int -> addProperty("intValue", value.toLong().toString())
                is Long -> addProperty("intValue", value.toString())
                is Double -> addProperty("doubleValue", value)
                is Float -> addProperty("doubleValue", value.toDouble())
                else -> addProperty("stringValue", value.toString())
            }
        }

    private fun hashHex(
        seed: String,
        byteCount: Int,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val slice = digest.copyOf(byteCount)
        if (slice.all { it == 0.toByte() }) slice[0] = 1
        return toHex(slice)
    }

    private fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
