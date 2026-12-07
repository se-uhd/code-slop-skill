package de.seuhd.codeslop.cli.writing

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class TropesTest {
    @TempDir
    lateinit var dir: Path

    private val catalog = "# AI tropes\n\n" + (1..5).joinToString("") { "## Trope $it\n\nText $it & more.\n\n" }

    private fun fetch(response: Tropes.Response): Result<String> = Tropes { response }.fetch()

    private fun file(
        name: String,
        bytes: ByteArray
    ): Path = Files.write(dir.resolve(name), bytes)

    private fun failure(vararg files: Path): String =
        TropesText
            .read(files.toList())
            .exceptionOrNull()
            ?.message
            .orEmpty()

    @Test
    fun `a body in Markdown is the catalog, and a page gives it from its data URI or from its block`() {
        val percent = URLEncoder.encode(catalog, Charsets.UTF_8).replace("+", "%20")
        val base64 = Base64.getEncoder().encodeToString(catalog.toByteArray())
        val escaped = catalog.replace("&", "&amp;").replace("Text 1", "Text&#32;1&#x21;")

        assertThat(Tropes.extract(catalog)).isEqualTo(catalog)
        assertThat(
            Tropes.extract("<!DOCTYPE html><a href=\"data:text/markdown;charset=utf-8,$percent\">")
        ).isEqualTo(catalog)
        assertThat(Tropes.extract("<html><a href=\"data:text/markdown;base64,$base64\">")).isEqualTo(catalog)
        assertThat(
            Tropes.extract("<html><pre class=\"x\">$escaped</pre>")
        ).isEqualTo(catalog.replace("Text 1", "Text 1!"))
        assertThat(Tropes.extract("<html><pre>Not found</pre>")).isNull()
        assertThat(Tropes.extract("# One\n\n## Two\n")).isNull()
        assertThat(Tropes.extract(" ")).isNull()
        assertThat(Tropes.dataUri("data:text/markdown;base64,%%%")).isEmpty()
        assertThat(Tropes.dataUri("data:text/markdown")).isEmpty()
        assertThat(Tropes.unquote("a%C3%A4b%2x%")).isEqualTo("a\u00e4b%2x%")
        assertThat(Tropes.unescape("&lt;&unknown;&#xZZ;&#9999999999;")).isEqualTo("<&unknown;&#xZZ;&#9999999999;")
    }

    @Test
    fun `a body equals a body with the same bytes, and its hash code follows the bytes`() {
        val body: Tropes.Response = Tropes.Response.Body("# A".toByteArray())
        val same = Tropes.Response.Body("# A".toByteArray())
        val other = Tropes.Response.Body("# B".toByteArray())

        assertThat(body).isEqualTo(same).isNotEqualTo(other).isNotEqualTo(Tropes.Response.Failure("# A"))
        assertThat(body.hashCode()).isEqualTo(same.hashCode()).isNotEqualTo(other.hashCode())
    }

    @Test
    fun `a fetch returns the catalog or an error that names the local copy`() {
        assertThat(fetch(Tropes.Response.Body(catalog.toByteArray())).getOrThrow()).isEqualTo(catalog)
        listOf(
            Tropes.Response.Failure("HTTP 503"),
            Tropes.Response.Body(ByteArray(2_000_001) { 'a'.code.toByte() }),
            Tropes.Response.Body(" ".toByteArray()),
            Tropes.Response.Body("<html><body>Moved</body></html>".toByteArray())
        ).forEach { response ->
            assertThat(fetch(response).exceptionOrNull()?.message).contains("--tropes=<path>", Tropes.URL)
        }
        assertThat(
            Tropes.describe(catalog)
        ).matches("fetched ${catalog.length} bytes, 5 trope heading\\(s\\), sha256 [0-9a-f]{12}")
    }

    @Test
    fun `the client sends the user agent of code-slop and reads the status and the body`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { exchange ->
            val body = exchange.requestHeaders.getFirst("User-Agent").toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/missing") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"

            assertThat(
                (Tropes.http("$base/ok") as Tropes.Response.Body).bytes.decodeToString()
            ).isEqualTo(Tropes.USER_AGENT)
            assertThat(Tropes.http("$base/missing")).isEqualTo(Tropes.Response.Failure("HTTP 404"))
            assertThat(
                (Tropes.http("http://127.0.0.1:1/closed") as Tropes.Response.Failure).toString()
            ).doesNotContain("null")
            assertThat(Tropes.http("not a url")).isInstanceOf(Tropes.Response.Failure::class.java)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a failed request names DNS, TLS, or the connection, and never a message of null`() {
        val connection = requestFailure(ConnectException())
        val dns = requestFailure(IOException("x", UnknownHostException("h")))
        val tls = requestFailure(SSLException("bad"))

        assertThat(connection).contains("connection").doesNotContain("null")
        assertThat(dns).contains("DNS")
        assertThat(tls).contains("TLS", "bad")
        assertThat(setOf(connection, dns, tls)).hasSize(3)
        assertThat(requestFailure(IOException("disk"))).contains("IOException", "disk")
    }

    @Test
    fun `the checks count white space and the starts of lines as Python does`() {
        val headings = (1..5).joinToString("") { "## Trope $it\n" }

        assertThat(TropesText.looksLikeCatalog("\u0085\u3000\n# T\n$headings")).isTrue()
        assertThat(TropesText.looksLikeCatalog("\u200b# T\n$headings")).isFalse()
        assertThat(TropesText.trimStart("\u0085\u3000")).isEmpty()
        assertThat(TropesText.looksLikeCatalog("# T\n${headings.replace("## Trope 5", "## \u00a0Trope 5")}")).isFalse()
        assertThat(TropesText.headings("## a\r## b\u0085## c\u2028## d\r\n## e")).isEqualTo(2)
        assertThat(TropesText.headings("## \u00a0a\n## \tb\n## \n##c\n ## d\n## \u200be")).isEqualTo(1)
        val page = "\u0085<!DOCTYPE html><pre>${catalog.replace("&", "&amp;")}</pre>"
        assertThat(Tropes.extract(page)).isEqualTo(catalog)
        assertThat(fetch(Tropes.Response.Body("\u0085\u3000".toByteArray())).exceptionOrNull()?.message)
            .contains("empty")
    }

    @Test
    fun `a local copy is its files in their order, with the checks and the hash of a download`() {
        val cut = catalog.indexOf("## Trope 3")
        val head = file("head.md", catalog.take(cut).toByteArray())
        val tail = file("tail.md", catalog.drop(cut).toByteArray())
        val full = file("full.md", (catalog + "x".repeat(2_000_000 - catalog.length)).toByteArray())
        val extra = file("extra.md", "x".toByteArray())

        assertThat(TropesText.read(listOf(head, tail)).getOrThrow()).isEqualTo(catalog)
        assertThat(failure(tail, head)).contains(tail.toString(), head.toString())
        assertThat(TropesText.read(listOf(full)).getOrThrow()).hasSize(2_000_000)
        assertThat(failure(full, extra)).contains("2000000")
        assertThat(failure(full, extra, dir.resolve("missing.md")))
            .contains("2000000")
            .doesNotContain("Exception")
        assertThat(
            Tropes.describe(TropesText.read(listOf(head, tail)).getOrThrow())
        ).isEqualTo(Tropes.describe(catalog))
    }

    @Test
    fun `a local copy without trope headings, empty, missing, or not UTF-8 is no catalog`() {
        val copies =
            mapOf(
                "headings" to "# AI tropes\n\nBody.\n".toByteArray(),
                "empty" to ByteArray(0),
                "blank" to " \n\u3000\n".toByteArray(),
                "encoding" to catalog.toByteArray() + byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte())
            ).mapValues { (name, bytes) -> file("$name.md", bytes) }
        val reasons = copies.mapValues { (_, path) -> failure(path).substringAfter("$path ") }
        val denied = file("denied.md", catalog.toByteArray()).also { Files.setPosixFilePermissions(it, emptySet()) }
        val unreadable = listOf(dir.resolve("missing.md"), dir, denied).map { TropesText.read(listOf(it)) }

        assertThat(copies).allSatisfy { _, path -> assertThat(failure(path)).contains(path.toString()) }
        assertThat(reasons.getValue("empty")).isEqualTo(reasons.getValue("blank"))
        assertThat(reasons.filterKeys { it != "blank" }.values.toSet()).hasSize(3)
        assertThat(unreadable.map { result -> result.exceptionOrNull()?.cause?.let { it::class } }).containsExactly(
            NoSuchFileException::class,
            IOException::class,
            AccessDeniedException::class
        )
        assertThat(unreadable.map { it.exceptionOrNull()?.message.orEmpty() }).allSatisfy {
            assertThat(it).contains(dir.toString())
        }
    }

    @Test
    fun `the timeout covers a body that stalls after the headers`() {
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stalled") { exchange ->
            exchange.sendResponseHeaders(HTTP_OK, STALLED_LENGTH)
            exchange.responseBody.write("# Tropes\n".toByteArray())
            exchange.responseBody.flush()
            release.await(STALL_SECONDS, TimeUnit.SECONDS)
            exchange.close()
        }
        server.start()
        try {
            val start = System.nanoTime()
            val response = Tropes.http("http://127.0.0.1:${server.address.port}/stalled")

            assertThat((response as Tropes.Response.Failure).reason).contains("timed out")
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(STALL_SECONDS))
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test
    fun `the client takes a body of the largest size that the check measures and refuses a longer one`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        listOf(0, 1).forEach { extra ->
            server.createContext("/size$extra") { exchange ->
                val body = ByteArray(LARGEST_BODY + extra) { 'x'.code.toByte() }
                exchange.sendResponseHeaders(HTTP_OK, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"

            val largest = Tropes.http("$base/size0")
            val longer = Tropes.http("$base/size1")

            assertThat((largest as Tropes.Response.Body).bytes).hasSize(LARGEST_BODY)
            assertThat((longer as Tropes.Response.Failure).reason).contains("$LARGEST_BODY")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a body above its capacity cancels the subscription once and fails, and later bytes change nothing`() {
        val subscription = CountingSubscription()
        val limited = LimitedBody(CAPACITY)

        limited.onSubscribe(subscription)
        listOf("abc", "de", "f").forEach { limited.onNext(listOf(ByteBuffer.wrap(it.toByteArray()))) }
        limited.onComplete()

        assertThat(subscription.cancels).isEqualTo(1)
        assertThatThrownBy { limited.getBody().toCompletableFuture().join() }
            .hasCauseInstanceOf(IOException::class.java)
    }

    private class CountingSubscription : Flow.Subscription {
        var cancels = 0

        override fun request(n: Long) = Unit

        override fun cancel() {
            cancels++
        }
    }

    private companion object {
        const val HTTP_OK = 200
        const val CAPACITY = 4L
        const val LARGEST_BODY = 2_000_001
        const val STALLED_LENGTH = 100_000L
        const val STALL_SECONDS = 60L
    }
}
