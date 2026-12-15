package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path

/** An MCP tool that posts a text: a regular expression for its name, and the input fields that hold the text. */
data class PostTool(
    val name: Regex,
    val fields: List<String>
) {
    companion object {
        /** The tools of `[[hook.post-tools]]` of [config], each with `name` and `fields`. */
        fun of(config: Config): List<PostTool> =
            config.tables("hook.post-tools").mapNotNull { table ->
                val name = table.string("name") ?: return@mapNotNull null
                PostTool(Regex(name, RegexOption.IGNORE_CASE), table.strings("fields") ?: listOf("text"))
            }
    }
}

/**
 * The texts that a tool call posts, and the reasons why code-slop cannot read some of them, such as a body from a
 * variable or a missing file.
 */
data class Found(
    val texts: List<Text> = emptyList(),
    val unreadable: List<String> = emptyList()
) {
    operator fun plus(other: Found): Found = Found(texts + other.texts, unreadable + other.unreadable)

    fun isEmpty(): Boolean = texts.isEmpty() && unreadable.isEmpty()

    companion object {
        /**
         * The text [value] of the option [label], or the reason why code-slop cannot read it. [value] is null when
         * code-slop cannot read its [source], and holds an expansion when only the shell can resolve it.
         */
        fun of(
            label: String,
            value: String?,
            markdown: Boolean = true,
            source: String = "its text"
        ): Found =
            when {
                value == null -> Found(unreadable = listOf("$label: code-slop cannot read $source"))
                ShellLine.unknown(value) -> Found(unreadable = listOf("$label: the text comes from an expansion"))
                else -> Found(listOf(Text(label, ShellLine.shown(value), markdown)))
            }
    }
}

/**
 * Finds the texts that a tool call posts, in a shell command or in the input of an MCP tool. `ShellCommands` parses a
 * shell command and never runs it. A command posts with gh or glab, with the merge request options of `git push`, or
 * with a call to the GitHub or GitLab API. A text that code-slop cannot read, and a line with a posting tool that the
 * parser cannot follow, add a reason to [Found.unreadable] (docs/design.md, posts).
 */
object Posts {
    /** The texts that [command] posts when it runs in [cwd]. */
    fun ofCommand(
        command: String,
        cwd: Path
    ): Found {
        val line = ShellCommands.of(command, ShellFiles({ read(cwd, it) }, cwd))
        val mentioned = mentions(command)
        val found = line.commands.fold(Found()) { found, run -> found + posts(run, mentioned) }
        val unchecked =
            line.unchecked
                .takeIf { mentioned }
                .orEmpty()
        return found + Found(unreadable = unchecked.map { "code-slop cannot follow this line, because $it" })
    }

    /** The texts in the input fields of [event] when its tool is one of the posting [tools]. */
    fun ofTool(
        event: HookEvent,
        tools: List<PostTool>
    ): List<Text> =
        tools.filter { it.name.matches(event.tool) }.flatMap { tool ->
            tool.fields.mapNotNull { field -> posted(event.input[field])?.let { Text("${event.tool} $field", it) } }
        }

    /** Whether [line] contains a tool or an option that posts a text, also inside quotes or after a backslash. */
    fun mentions(line: String): Boolean = MENTION.containsMatchIn(line.replace(QUOTING, ""))

    private fun posts(
        run: ShellLine.Command,
        mentioned: Boolean
    ): Found =
        when (run.name) {
            "gh" -> options(run, "gh", GH)
            "glab" -> options(run, "glab", GLAB)
            "git" -> push(run, mentioned)
            "curl" -> ApiPosts.curl(run, mentioned)
            else -> if (ShellLine.MARK in run.name) guessed(run, mentioned) else Found()
        }

    private fun guessed(
        run: ShellLine.Command,
        mentioned: Boolean
    ): Found {
        val posts =
            ShellCommands.TOOLS.any { tool ->
                !posts(run.copy(words = listOf(tool) + run.arguments), mentioned).isEmpty()
            }
        val name = ShellLine.shown(run.words.first())
        return if (posts) {
            Found(
                unreadable = listOf("$name: the name of the command comes from an expansion")
            )
        } else {
            Found()
        }
    }

    private fun options(
        run: ShellLine.Command,
        tool: String,
        commands: Map<String, Map<String, Verb>>
    ): Found {
        val args = run.arguments
        val words = HEAD.parse(args).positional
        val noun = words.getOrNull(0)
        val verb = words.getOrNull(1)
        val spec = commands[noun]?.get(verb)
        if (noun == "api") return ApiPosts.api(run, tool)
        return Flags(
            spec?.options.orEmpty(),
            spec?.valued.orEmpty()
        ).parse(args).options.fold(Found()) { found, (option, value) ->
            val label = "$tool $noun $verb $option"
            found +
                when (option) {
                    "--title" -> Found.of(label, value, markdown = false)
                    "--body-file" -> Found.of(label, run.file(value), source = run.source(value))
                    else -> Found.of(label, value)
                }
        }
    }

    private fun push(
        run: ShellLine.Command,
        mentioned: Boolean
    ): Found {
        val args = run.arguments
        var index = 0
        val configured = mutableListOf<String>()
        while (index < args.size && args[index].startsWith("-")) {
            if (args[index] == "-c") args.getOrNull(index + 1)?.let { configured += it }
            index += if (args[index] in GIT_VALUED) 2 else 1
        }
        if (args.getOrNull(index) != "push") return Found()
        val pushOptions =
            configured
                .filter {
                    it
                        .substringBefore(
                            '='
                        ).equals(PUSH_OPTION, ignoreCase = true)
                }.map { it.substringAfter('=') } +
                PUSH.parse(args.drop(index + 1)).options.map { it.second }
        return pushOptions.fold(Found()) { found, option ->
            val key = option.substringBefore('=')
            found +
                when {
                    key in MERGE_REQUEST && '=' in option -> {
                        Found.of("git push -o $key", option.substringAfter('='), markdown = key.endsWith("description"))
                    }

                    ShellLine.MARK in key && mentioned -> {
                        Found(unreadable = listOf("git push -o: the push option comes from an expansion"))
                    }

                    else -> {
                        Found()
                    }
                }
        }
    }

    internal fun read(
        directory: Path,
        argument: String,
        home: String = home()
    ): String? {
        val file = resolve(directory, argument, home) ?: return null
        return runCatching {
            if (Files.isRegularFile(file) &&
                Files.size(file) <= ScriptFiles.MAX_FILE
            ) {
                String(Files.readAllBytes(file))
            } else {
                null
            }
        }.getOrNull()
    }

    // ADR-016 the one expansion of ~ in the hook, with home, the directory that home() gives
    internal fun resolve(
        directory: Path,
        argument: String,
        home: String = home()
    ): Path? {
        val expanded = if (argument.startsWith("~") && anchored(argument)) home + argument.substring(1) else argument
        return runCatching { directory.resolve(expanded).normalize() }.getOrNull()
    }

    // ADR-016 whether word names a path that resolve places without the directory of the command: an absolute path, or
    // ~ or a path below it
    internal fun anchored(word: String): Boolean = word.startsWith("/") || word == "~" || word.startsWith("~/")

    // ADR-016 the directory with which the shell expands ~: HOME of the environment of the hook, or the home of the
    // user when HOME is not set
    internal fun home(environment: Map<String, String> = System.getenv()): String =
        environment["HOME"] ?: System.getProperty("user.home")

    private data class Verb(
        val options: Map<String, String>,
        val valued: String
    )

    private const val PUSH_OPTION = "push.pushOption"
    private val QUOTING = Regex("""[\\'"]""")
    private val MENTION =
        Regex(
            """(?<![\w.-])(gh|glab)(?![\w-])|merge_request\.|pushoption|api\.github\.com|/api/v[34]/|/api/graphql""",
            RegexOption.IGNORE_CASE
        )
    private val HEAD = Flags(emptyMap(), "R", setOf("--repo", "--hostname"))
    private val TITLE = mapOf("--title" to "--title", "-t" to "--title")
    private val BODY =
        mapOf(
            "--body" to "--body",
            "-b" to "--body",
            "--body-file" to "--body-file",
            "-F" to "--body-file"
        )
    private val COMMENT = mapOf("--comment" to "--comment", "-c" to "--comment")
    private val GH =
        mapOf(
            "pr" to
                mapOf(
                    "create" to Verb(TITLE + BODY, "aBbFHlmpRrTt"),
                    "edit" to Verb(TITLE + BODY, "BbFmRt"),
                    "comment" to Verb(BODY, "bFR"),
                    "review" to Verb(BODY, "bFR"),
                    "close" to Verb(COMMENT, "cR"),
                    "reopen" to Verb(COMMENT, "cR")
                ),
            "issue" to
                mapOf(
                    "create" to Verb(TITLE + BODY, "abFlmpRTt"),
                    "edit" to Verb(TITLE + BODY, "bFmRt"),
                    "comment" to Verb(BODY, "bFR"),
                    "close" to Verb(COMMENT, "cRr"),
                    "reopen" to Verb(COMMENT, "cR")
                )
        )
    private val GLAB_TEXTS = TITLE + mapOf("--description" to "--description", "-d" to "--description")
    private val GLAB_NOTE = mapOf("--message" to "--message", "-m" to "--message")
    private val GLAB =
        listOf("mr", "issue").associateWith {
            mapOf(
                "create" to Verb(GLAB_TEXTS, "abdlmRst"),
                "update" to Verb(GLAB_TEXTS, "abdlmRst"),
                "note" to Verb(GLAB_NOTE, "mR"),
                "comment" to Verb(GLAB_NOTE, "mR")
            )
        }
    private val PUSH =
        Flags(mapOf("-o" to "-o", "--push-option" to "-o"), "", setOf("--repo", "--receive-pack", "--exec"))
    private val GIT_VALUED = setOf("-C", "-c", "--git-dir", "--work-tree", "--namespace", "--config-env")
    private val MERGE_REQUEST = setOf("merge_request.title", "merge_request.description")
}

private fun posted(value: Any?): String? =
    when (value) {
        is String -> value
        is List<*> -> value.filterIsInstance<String>().takeIf { it.isNotEmpty() }?.joinToString("\n")
        else -> null
    }
