package de.seuhd.codeslop.cli.writing

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class TropesTest {
    private val catalog = "# AI tropes\n\n" + (1..5).joinToString("") { "## Trope $it\n\nText $it & more.\n\n" }

    private fun fetch(response: Tropes.Response): Result<String> = Tropes { response }.fetch()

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

    private companion object {
        const val HTTP_OK = 200
        const val STALLED_LENGTH = 100_000L
        const val STALL_SECONDS = 60L
    }
}
