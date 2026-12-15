package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.json.Json
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

internal object ApiPosts {
    /** The texts that [run] sends with the `api` command of [tool], which is `gh` or `glab`. */
    fun api(
        run: ShellLine.Command,
        tool: String
    ): Found {
        val parsed = API.parse(run.arguments)
        val endpoint = parsed.positional.getOrNull(1)
        val method = parsed.options.lastOrNull { it.first == METHOD }?.second
        val sent = parsed.options.filter { it.first != METHOD }
        val target = endpoint?.let { target(it) }
        if (endpoint == null || target == null || !writes(method, sent.isNotEmpty())) return Found()
        val label = "$tool api ${ShellLine.shown(endpoint)}"
        val body = Body(label)
        sent.forEach { (option, value) ->
            val key = value.substringBefore('=')
            val content = value.substringAfter('=', "")
            when (option) {
                "--input" -> {
                    body.json("--input", run.file(value), run.source(value))
                }

                "-F" if content.startsWith("@") -> {
                    body.field(key, run.file(content.drop(1)), run.source(content.drop(1)))
                }

                else -> {
                    body.field(key, content)
                }
            }
        }
        return body.texts(target)
    }

    /**
     * The texts that `curl` in [run] sends to the GitHub or GitLab API. When the line contains a posting tool
     * ([mentioned]), a URL from an expansion counts as unreadable.
     */
    fun curl(
        run: ShellLine.Command,
        mentioned: Boolean
    ): Found {
        val parsed = CURL.parse(run.arguments)
        val urls = parsed.positional + parsed.options.filter { it.first == "--url" }.map { it.second }
        val method = parsed.options.lastOrNull { it.first == METHOD }?.second
        val sent = parsed.options.filter { it.first in DATA }
        val get = run.arguments.any { it == "-G" || it == "--get" }
        if (get || !writes(method, sent.isNotEmpty())) return Found()
        return urls.fold(Found()) { found, url ->
            val api = API_URL.containsMatchIn(url)
            val target = if (api) target(url) else null
            found +
                when {
                    target != null -> {
                        curlBody(run, url, sent).texts(target)
                    }

                    !api && ShellLine.MARK in url && mentioned -> {
                        Found(unreadable = listOf("curl ${ShellLine.shown(url)}: the URL comes from an expansion"))
                    }

                    else -> {
                        Found()
                    }
                }
        }
    }

    private fun curlBody(
        run: ShellLine.Command,
        url: String,
        sent: List<Pair<String, String>>
    ): Body {
        val body = Body("curl ${ShellLine.shown(url)}")
        form(url.substringAfter('?', "")).forEach { (key, value) -> body.field(key, value) }
        sent.forEach { (option, value) ->
            val file =
                when {
                    option == "-T" -> value
                    value.startsWith("@") && option != "--data-raw" -> value.drop(1)
                    else -> null
                }
            val text = if (file != null) run.file(file) else value
            val source = file?.let(run::source) ?: "its text"
            when (option) {
                "--data-urlencode" -> encoded(run, body, value)
                "-F", "--form-string" -> formField(run, body, option, value)
                else -> body.data(option, text, source)
            }
        }
        return body
    }

    private fun encoded(
        run: ShellLine.Command,
        body: Body,
        value: String
    ) {
        val at = value.indexOf('@')
        val equals = value.indexOf('=')
        if (at >= 0 && equals !in 0..at) {
            val file = value.substring(at + 1)
            body.field(value.substring(0, at), run.file(file), run.source(file))
        } else {
            body.field(if (equals > 0) value.substring(0, equals) else "", value.substring(equals + 1))
        }
    }

    private fun formField(
        run: ShellLine.Command,
        body: Body,
        option: String,
        value: String
    ) {
        val key = value.substringBefore('=')
        val content = value.substringAfter('=', "")
        val file = content.drop(1).takeIf { option != "--form-string" && content.isNotEmpty() && content[0] in "@<" }
        if (file != null) body.field(key, run.file(file), run.source(file)) else body.field(key, content)
    }

    private fun writes(
        method: String?,
        sends: Boolean
    ): Boolean = method?.uppercase() in WRITES || (method == null && sends)

    private fun target(endpoint: String): Target? {
        val path =
            endpoint.substringBefore('?').let {
                if ("://" in
                    it
                ) {
                    it.substringAfter("://").substringAfter('/', "")
                } else {
                    it
                }
            }
        val segments = path.split('/').filter { it.isNotEmpty() }
        return when {
            segments.lastOrNull() == "graphql" -> Target.GRAPHQL
            segments.any { it in TEXTS } || ShellLine.MARK in path -> Target.TEXT
            else -> null
        }
    }

    private fun form(text: String): List<Pair<String, String>> =
        text.split('&').filter { it.isNotEmpty() }.map { part ->
            decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
        }

    private fun decode(text: String): String =
        runCatching {
            URLDecoder.decode(text, StandardCharsets.UTF_8)
        }.getOrDefault(text)

    private enum class Target { TEXT, GRAPHQL }

    private class Body(
        private val label: String
    ) {
        private val fields = mutableListOf<Triple<String, String?, String>>()
        private val documents = mutableListOf<Any?>()
        private var unreadable = Found()

        /** Adds the field [key] with [value], which is null when code-slop cannot read its [source]. */
        fun field(
            key: String,
            value: String?,
            source: String = "its text"
        ) {
            fields += Triple(key, value, source)
        }

        /** Adds the text of `-d`, `--data`, or `--json`, as JSON for `--json` or a leading `{`, else as form fields. */
        fun data(
            option: String,
            text: String?,
            source: String
        ) {
            when {
                text == null || ShellLine.unknown(text) -> {
                    unreadable +=
                        Found.of("$label $option", text, source = source)
                }

                option == "--json" || text.trimStart().startsWith("{") -> {
                    json(option, text, source)
                }

                else -> {
                    form(text).forEach { (key, value) -> field(key, value) }
                }
            }
        }

        /** Adds the JSON document of [option], or the reason why code-slop cannot read it. */
        fun json(
            option: String,
            text: String?,
            source: String
        ) {
            val document = text?.let { runCatching { Json.parse(it) }.getOrNull() }
            if (document is Map<*, *>) {
                documents += document
            } else {
                unreadable += Found(unreadable = listOf("$label $option: code-slop cannot read $source as JSON"))
            }
        }

        fun texts(target: Target): Found = unreadable + if (target == Target.GRAPHQL) graphql() else rest()

        private fun rest(): Found =
            fields.filter { (key) -> TEXT_KEY.containsMatchIn(key) }.fold(Found()) { found, (key, value, source) ->
                found + Found.of("$label $key", value, markdown = "title" !in key, source)
            } +
                documents.flatMap { strings(it) }.fold(Found()) { found, (key, value) ->
                    found +
                        Found.of("$label $key", value)
                }

        private fun graphql(): Found {
            val field = fields.lastOrNull { it.first == "query" }
            val query =
                if (field !=
                    null
                ) {
                    field.second
                } else {
                    documents.firstNotNullOfOrNull { (it as Map<*, *>)["query"] as? String }
                }
            val variables = fields.filter { it !== field } + documents.flatMap { variables(it) }
            return when {
                field != null && query == null -> Found.of("$label query", null, source = field.third)
                query == null -> Found()
                ShellLine.unknown(query) -> Found.of("$label query", query)
                !MUTATION.containsMatchIn(query) -> Found()
                else -> arguments(query, variables)
            }
        }

        private fun arguments(
            query: String,
            variables: List<Triple<String, String?, String>>
        ): Found {
            val blocks = BLOCK_ARGUMENT.findAll(query).map { it.groupValues[1] to it.groupValues[2].trimIndent() }
            val rest = BLOCK_ARGUMENT.replace(query, "")
            val strings = STRING_ARGUMENT.findAll(rest).map { it.groupValues[1] to unescape(it.groupValues[2]) }
            val named = VARIABLE_ARGUMENT.findAll(rest).map { it.groupValues[2] }.toSet()
            val values = variables.filter { (key) -> key in named || TEXT_KEY.containsMatchIn(key) }
            return (blocks + strings).fold(Found()) { found, (key, value) ->
                found +
                    Found.of("$label query $key", value)
            } +
                values.fold(Found()) { found, (key, value, source) ->
                    found +
                        Found.of("$label $key", value, source = source)
                }
        }

        private fun variables(document: Any?): List<Triple<String, String?, String>> {
            val values = ((document as? Map<*, *>)?.get("variables") as? Map<*, *>).orEmpty()
            return values.entries.flatMap { (key, value) ->
                if (value is String) {
                    listOf(Triple(key.toString(), value, "its text"))
                } else {
                    strings(value).map {
                        Triple(it.first, it.second, "its text")
                    }
                }
            }
        }

        private fun strings(value: Any?): List<Pair<String, String>> =
            when (value) {
                is Map<*, *> -> {
                    value.entries.flatMap { (key, item) ->
                        if (item is String &&
                            TEXT_KEY.matches(key.toString())
                        ) {
                            listOf(key.toString() to item)
                        } else {
                            strings(item)
                        }
                    }
                }

                is List<*> -> {
                    value.flatMap { strings(it) }
                }

                else -> {
                    emptyList()
                }
            }

        private fun unescape(text: String): String =
            Regex("""\\(.)""").replace(text) { match ->
                when (val c = match.groupValues[1]) {
                    "n" -> "\n"
                    "t" -> "\t"
                    else -> c
                }
            }
    }

    private const val METHOD = "-X"
    private val WRITES = setOf("POST", "PATCH", "PUT")
    private val TEXTS =
        setOf("issues", "pulls", "merge_requests", "reviews", "comments", "replies", "notes", "discussions")
    private val TEXT_KEY = Regex("""(?:^|\[)(title|body|description)]?$""")
    private val MUTATION = Regex("""\bmutation\b""")
    private val STRING_ARGUMENT = Regex("""\b(body|title|description)\s*:\s*"((?:[^"\\]|\\.)*)"""")
    private val BLOCK_ARGUMENT = Regex("(?s)\\b(body|title|description)\\s*:\\s*\"\"\"(.*?)\"\"\"")
    private val VARIABLE_ARGUMENT = Regex("""\b(body|title|description)\s*:\s*\$(\w+)""")
    private val API_URL = Regex("""(?i)(?:^|//|\.)api\.github\.com(?:[/:?]|$)|/api/v[34](?:/|$)|/api/graphql""")
    private val DATA =
        setOf("-d", "--data-raw", "--data-urlencode", "--json", "-F", "--form", "--form-string", "-T")
    private val API =
        Flags(
            mapOf(
                "-X" to METHOD,
                "--method" to METHOD,
                "-f" to "-f",
                "--raw-field" to "-f",
                "-F" to "-F",
                "--field" to "-F",
                "--input" to "--input"
            ),
            "HpqtR",
            setOf("--header", "--hostname", "--preview", "--jq", "--template", "--cache", "--repo")
        )
    private val CURL =
        Flags(
            mapOf(
                "-X" to METHOD,
                "--request" to METHOD,
                "-d" to "-d",
                "--data" to "-d",
                "--data-ascii" to "-d",
                "--data-binary" to "-d",
                "--data-raw" to "--data-raw",
                "--data-urlencode" to "--data-urlencode",
                "--json" to "--json",
                "-F" to "-F",
                "--form" to "-F",
                "--form-string" to "--form-string",
                "-T" to "-T",
                "--upload-file" to "-T",
                "--url" to "--url"
            ),
            "AbcCDeEHKmoPQrtuUwxyYz",
            setOf(
                "--header",
                "--user",
                "--output",
                "--user-agent",
                "--cookie",
                "--cookie-jar",
                "--referer",
                "--write-out",
                "--max-time",
                "--connect-timeout",
                "--retry",
                "--config",
                "--proxy",
                "--cacert",
                "--cert",
                "--key",
                "--oauth2-bearer",
                "--resolve",
                "--range",
                "--dump-header"
            )
        )
}
