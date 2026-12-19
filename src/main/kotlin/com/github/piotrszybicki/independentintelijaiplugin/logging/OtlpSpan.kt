package com.github.piotrszybicki.independentintelijaiplugin.logging

internal data class OtlpSpan(
    val traceId: String,
    val spanId: String,
    val parentSpanId: String = "",
    val name: String,
    val kind: Int,
    val startTimeUnixNano: Long,
    val endTimeUnixNano: Long,
    val attributes: Map<String, Any?>,
    val statusCode: Int,
    val statusMessage: String = "",
    val serviceName: String? = null,
)
