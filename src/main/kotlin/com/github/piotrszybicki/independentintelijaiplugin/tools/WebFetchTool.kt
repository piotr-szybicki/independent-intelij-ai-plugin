package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

class WebFetchTool : AICodingAgentTool {
    override val name = "web_fetch"
    override val description = "Fetch a public HTTPS page without authentication and return its visible text."
    override val inputSchema =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "url",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty("description", "Public HTTPS address to fetch.")
                        },
                    )
                },
            )
            add("required", JsonArray().apply { add("url") })
        }

    override fun execute(input: JsonObject): String {
        val url = input.get("url")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        if (url.isNullOrBlank()) return "Error: url must be a non-empty HTTPS address."
        return try {
            val page = WebFetch.fetch(url)
            "Source: ${page.url}\n\n${page.text}"
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            "Error: ${e.message ?: "Unable to fetch page."}"
        }
    }
}

internal data class FetchedPage(val url: String, val text: String)

internal object WebFetch {
    private const val MAX_BYTES = 2_000_000
    private const val MAX_CHARS = 55_000
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    fun fetch(address: String): FetchedPage {
        var uri = URI(address.trim())
        repeat(6) { attempt ->
            validate(uri)
            val request =
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
                    .header("Accept", "text/html, text/plain;q=0.9")
                    .header("User-Agent", "Mozilla/5.0 (compatible; WebFetch/1.0)")
                    .GET().build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { body ->
                val status = response.statusCode()
                if (status in 300..399) {
                    require(attempt < 5) { "Too many redirects." }
                    val location = response.headers().firstValue("location").orElseThrow {
                        IllegalArgumentException("Redirect has no destination.")
                    }
                    uri = uri.resolve(location)
                    return@repeat
                }
                require(status in 200..299) { "Page request failed (HTTP $status)." }
                val contentType = response.headers().firstValue("content-type").orElse("")
                require(
                    contentType.startsWith("text/html", true) || contentType.startsWith("text/plain", true) ||
                        contentType.startsWith("application/xhtml+xml", true),
                ) { "Unsupported content type: $contentType" }
                val bytes = body.readNBytes(MAX_BYTES + 1)
                require(bytes.size <= MAX_BYTES) { "Page exceeds the 2 MB download limit." }
                val charset =
                    Regex("charset\\s*=\\s*[\"']?([^;\\s\"']+)", RegexOption.IGNORE_CASE)
                        .find(contentType)?.groupValues?.get(1)
                val text = extractText(bytes, contentType, charset, uri.toString())
                require(text.isNotBlank()) { "Page contains no extractable text." }
                val result = if (text.length > MAX_CHARS) text.take(MAX_CHARS) + "\n\n[Page text truncated.]" else text
                return FetchedPage(uri.toString(), result)
            }
        }
        error("Too many redirects.")
    }

    internal fun extractText(
        bytes: ByteArray,
        contentType: String,
        charset: String?,
        url: String,
    ): String {
        val text =
            if (contentType.startsWith("text/plain", true)) {
                bytes.toString(charset?.let { java.nio.charset.Charset.forName(it) } ?: Charsets.UTF_8)
            } else {
                val document = Jsoup.parse(ByteArrayInputStream(bytes), charset, url)
                document.select("script, style, noscript, template, svg, canvas, iframe, head").remove()
                document.body().wholeText()
            }
        return text.trim().replace(Regex("[\\t\\x0B\\f\\r ]+"), " ")
            .replace(Regex("\\n[ ]*\\n(?:[ ]*\\n)+"), "\n\n")
    }

    private fun validate(uri: URI) {
        require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null) {
            "Only HTTPS URLs without embedded credentials are supported."
        }
        val addresses = InetAddress.getAllByName(uri.host)
        require(
            addresses.isNotEmpty() && addresses.all { address ->
                !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress &&
                    !address.isSiteLocalAddress && !address.isMulticastAddress &&
                    !(address is Inet6Address && (address.address[0].toInt() and 0xfe) == 0xfc)
            },
        ) { "Only public web addresses are supported." }
    }
}
