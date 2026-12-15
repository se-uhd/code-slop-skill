package de.seuhd.codeslop.cli.writing

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.UnresolvedAddressException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

/**
 * Downloads the AI trope catalog by ossama.is from tropes.fyi for the review skills, as `fetch_tropes.py` in ai-slop
 * does. The plugin does not bundle a copy, so a failed download is an error. A skill reviews against a local copy only
 * with `--tropes=<path>`, which [TropesText.read] checks as a download. [extract] takes the catalog from the data URI
 * of the download link or from the `<pre>` block of the page. A download and a local copy both have to pass
 * [TropesText.looksLikeCatalog]: a Markdown title first and at least five trope headings.
 */
class Tropes(
    private val transport: (String) -> Response = ::http
) {
    /** The response of the site: a [Body], or a [Failure] with its reason. */
    sealed interface Response {
        data class Body(
            val bytes: ByteArray
        ) : Response {
            override fun equals(other: Any?): Boolean = other is Body && bytes.contentEquals(other.bytes)

            override fun hashCode(): Int = bytes.contentHashCode()
        }

        data class Failure(
            val reason: String
        ) : Response
    }

    /** The catalog, or the error message that names `--tropes=<path>`. */
    fun fetch(): Result<String> {
        val response = transport(URL)
        val failure =
            when {
                response is Response.Failure -> response.reason
                response !is Response.Body -> null
                response.bytes.size > MAX_BYTES -> "response exceeds $MAX_BYTES bytes"
                TropesText.isBlank(decode(response.bytes)) -> "empty response"
                else -> null
            }
        val catalog = (response as? Response.Body)?.takeIf { failure == null }?.let { extract(decode(it.bytes)) }
        return when {
            failure != null -> Result.failure(IOException(error("catalog download failed", failure)))
            catalog == null -> Result.failure(IOException(error(NO_CATALOG, null)))
            else -> Result.success(catalog)
        }
    }

    private fun error(
        reason: String,
        detail: String?
    ): String =
        "${detail?.let {
            "fetching $URL failed: $it. "
        }.orEmpty()}$reason from $URL; pass --tropes=<path> to review against a local copy"

    companion object {
        const val URL = "https://tropes.fyi/tropes-md"
        const val USER_AGENT = "code-slop-skill (+https://github.com/se-uhd/code-slop-skill)"
        const val MAX_BYTES = 2_000_000
        const val MIN_HEADINGS = 5
        private const val TIMEOUT_SECONDS = 10L
        private const val SHORT_HASH = 12
        private const val HEAD = 200
        private const val HEX = 16
        private const val ESCAPE = 3
        private val SUCCESS = 200..299
        private const val NO_CATALOG = "response ${TropesText.STRUCTURE}"
        private val DATA_URI = Regex("""href="(data:text/markdown[^"]*)"""")
        private val PRE = Regex("""<pre[^>]*>(.*?)</pre>""", RegexOption.DOT_MATCHES_ALL)
        private val ENTITY = Regex("""&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);""")
        private val NAMED =
            mapOf(
                "amp" to "&",
                "lt" to "<",
                "gt" to ">",
                "quot" to "\"",
                "apos" to "'",
                "nbsp" to "\u00a0",
                "mdash" to "\u2014",
                "ndash" to "\u2013",
                "hellip" to "\u2026",
                "lsquo" to "\u2018",
                "rsquo" to "\u2019",
                "ldquo" to "\u201c",
                "rdquo" to "\u201d",
                "rarr" to "\u2192",
                "larr" to "\u2190"
            )

        /**
         * The catalog in [body]: the body itself, or, in an HTML page, the data URI of the download link or the `<pre>`
         * block.
         */
        fun extract(body: String): String? {
            if (TropesText.isBlank(body)) return null
            val head = TropesText.trimStart(body).take(HEAD).lowercase()
            val candidates =
                if (!head.startsWith("<!doctype") && "<html" !in head) {
                    listOf(body)
                } else {
                    listOfNotNull(
                        DATA_URI.find(body)?.let { dataUri(unescape(it.groupValues[1])) },
                        PRE.find(body)?.let { unescape(it.groupValues[1]) }
                    )
                }
            return candidates.firstOrNull(TropesText::looksLikeCatalog)
        }

        /** The size, the number of trope headings, and a SHA-256 prefix of [catalog], for the log of a run. */
        fun describe(catalog: String): String {
            val bytes = catalog.toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val count = TropesText.headings(catalog)
            return "fetched ${bytes.size} bytes, $count trope heading(s), sha256 ${digest.take(SHORT_HASH)}"
        }

        /** The text of a `data:` URI, in base64 or percent-encoded, or an empty string when the URI is malformed. */
        fun dataUri(uri: String): String {
            val header = uri.substringBefore(',')
            val payload = uri.substringAfter(',', "")
            if (payload.isEmpty()) return ""
            return if (";base64" in header.lowercase()) {
                runCatching { decode(Base64.getDecoder().decode(payload)) }.getOrDefault("")
            } else {
                unquote(payload)
            }
        }

        /** [text] with `%XX` escapes decoded as UTF-8, as `urllib.parse.unquote` decodes them. */
        fun unquote(text: String): String {
            val out = StringBuilder()
            var index = 0
            while (index < text.length) {
                val bytes = ByteArrayOutputStream()
                while (index + 2 < text.length && text[index] == '%' && hex(text, index + 1)) {
                    bytes.write(text.substring(index + 1, index + ESCAPE).toInt(HEX))
                    index += ESCAPE
                }
                if (bytes.size() > 0) {
                    out.append(decode(bytes.toByteArray()))
                } else {
                    out.append(text[index])
                    index++
                }
            }
            return out.toString()
        }

        private fun hex(
            text: String,
            at: Int
        ): Boolean = text[at].isHex() && text[at + 1].isHex()

        private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        /** [text] with the HTML character references that the page uses replaced by their characters. */
        fun unescape(text: String): String =
            ENTITY.replace(text) { match ->
                val name = match.groupValues[1]
                when {
                    name.startsWith("#x") || name.startsWith("#X") -> codePoint(name.drop(2).toIntOrNull(HEX))
                    name.startsWith("#") -> codePoint(name.drop(1).toIntOrNull())
                    else -> NAMED[name]
                } ?: match.value
            }

        private fun codePoint(code: Int?): String? =
            code
                ?.takeIf {
                    Character.isValidCodePoint(it)
                }?.let { String(Character.toChars(it)) }

        /** [bytes] as UTF-8, with a replacement character for a malformed sequence. */
        fun decode(bytes: ByteArray): String =
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes))
                .toString()

        /** Fetches [url] over HTTPS with [USER_AGENT] and a timeout of ten seconds for the headers and the body. */
        fun http(url: String): Response =
            try {
                val client =
                    HttpClient
                        .newBuilder()
                        .connectTimeout(
                            Duration.ofSeconds(TIMEOUT_SECONDS)
                        ).followRedirects(HttpClient.Redirect.NORMAL)
                        .build()
                val request =
                    HttpRequest
                        .newBuilder(URI.create(url))
                        .header("User-Agent", USER_AGENT)
                        .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                        .GET()
                        .build()
                val future = client.sendAsync(request) { LimitedBody(MAX_BYTES + 1L) }
                val response =
                    try {
                        future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    } catch (_: TimeoutException) {
                        future.cancel(true)
                        throw HttpTimeoutException("the body did not arrive in time")
                    } catch (e: ExecutionException) {
                        throw e.cause ?: e
                    }
                if (response.statusCode() !in SUCCESS) {
                    Response.Failure("HTTP ${response.statusCode()}")
                } else {
                    Response.Body(response.body())
                }
            } catch (e: HttpConnectTimeoutException) {
                Response.Failure("request timed out (timeout: $TIMEOUT_SECONDS seconds): ${e.message}")
            } catch (e: HttpTimeoutException) {
                Response.Failure("request timed out (timeout: $TIMEOUT_SECONDS seconds): ${e.message}")
            } catch (e: IOException) {
                Response.Failure(requestFailure(e))
            } catch (e: IllegalArgumentException) {
                Response.Failure("${e.javaClass.simpleName}: ${e.message}")
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Response.Failure("interrupted")
            }
    }
}

// ADR-001 the body up to its capacity, as BodyHandlers.limiting of Java 25 delivers it, and an IOException above it
internal class LimitedBody(
    private val capacity: Long
) : HttpResponse.BodySubscriber<ByteArray> {
    private val body = CompletableFuture<ByteArray>()
    private val bytes = ByteArrayOutputStream()
    private var subscription: Flow.Subscription? = null

    override fun getBody(): CompletionStage<ByteArray> = body

    override fun onSubscribe(subscription: Flow.Subscription) {
        this.subscription = subscription
        subscription.request(Long.MAX_VALUE)
    }

    override fun onNext(item: List<ByteBuffer>) {
        if (body.isDone) return
        item.forEach { buffer ->
            val chunk = ByteArray(buffer.remaining())
            buffer.get(chunk)
            bytes.write(chunk)
        }
        if (bytes.size() > capacity) {
            subscription?.cancel()
            body.completeExceptionally(IOException("the body has more than $capacity bytes"))
        }
    }

    override fun onError(throwable: Throwable) {
        body.completeExceptionally(throwable)
    }

    override fun onComplete() {
        body.complete(bytes.toByteArray())
    }
}

/** The reason for a failed request in the terms of `fetch_tropes.py`: DNS, TLS, or the connection. */
fun requestFailure(e: IOException): String {
    val causes = generateSequence<Throwable>(e) { it.cause }
    val detail = causes.firstNotNullOfOrNull { it.message } ?: causes.last().javaClass.simpleName
    return when {
        causes.any { it is UnknownHostException || it is UnresolvedAddressException } -> {
            "the host name does not resolve (DNS): $detail"
        }

        causes.any { it is SSLException } -> {
            "TLS failed: $detail"
        }

        causes.any { it is ConnectException } -> {
            "the connection failed: $detail"
        }

        else -> {
            "${e.javaClass.simpleName}: $detail"
        }
    }
}
