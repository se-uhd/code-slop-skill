package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Files
import java.nio.file.Path

/** A tool of an MCP server that posts a text: its name as a regular expression, and the input fields with the text. */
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
 * Finds the texts that a tool call posts, from the command of a shell call or the input of an MCP tool. A shell
 * command is parsed and never run: `gh pr` and `gh issue` with `create`, `edit`, `comment`, and `review`, `git push`
 * with `-o merge_request.title=` or `merge_request.description=`, and `glab mr` and `glab issue` with `create`,
 * `update`, and `note`. A body comes from its option, from the file of `--body-file` or `-F`, which the hook reads,
 * or from the standard input of the command, such as a heredoc.
 */
object Posts {
    /** The texts that [command] posts when it runs in [cwd]. */
    fun ofCommand(
        command: String,
        cwd: Path
    ): List<Text> {
        var directory = cwd
        val commands = ShellLine(command) { read(directory, it) }.commands()
        return commands.flatMap { line ->
            if (line.name == "cd") {
                line.arguments.firstOrNull()?.let { directory = resolve(directory, it) ?: directory }
                emptyList()
            } else {
                posts(line, directory)
            }
        }
    }

    /** The texts in the input fields of a call of a tool of [tools] that posts. */
    fun ofTool(
        event: HookEvent,
        tools: List<PostTool>
    ): List<Text> =
        tools.filter { it.name.matches(event.tool) }.flatMap { tool ->
            tool.fields.mapNotNull { field -> text(event.input[field])?.let { Text("${event.tool} $field", it) } }
        }

    private fun text(value: Any?): String? =
        when (value) {
            is String -> value
            is List<*> -> value.filterIsInstance<String>().takeIf { it.isNotEmpty() }?.joinToString("\n")
            else -> null
        }

    private fun posts(
        command: ShellLine.Command,
        directory: Path
    ): List<Text> {
        val args = command.arguments
        return when (command.name) {
            "gh" -> gh(args, command.stdin, directory)
            "glab" -> glab(args)
            "git" -> push(args)
            else -> emptyList()
        }
    }

    private fun gh(
        args: List<String>,
        stdin: String?,
        directory: Path
    ): List<Text> {
        val (noun, verb) = (args + listOf("", "")).let { it[0] to it[1] }
        val verbs =
            if (noun == "pr") {
                GH_PR_VERBS
            } else if (noun == "issue") {
                GH_ISSUE_VERBS
            } else {
                emptySet()
            }
        if (verb !in verbs) return emptyList()
        val name = "gh $noun $verb"
        return options(args.drop(2), GH_OPTIONS).mapNotNull { (option, value) ->
            when (option) {
                "title" -> {
                    Text("$name --title", value, markdown = false)
                }

                "body" -> {
                    Text("$name --body", value)
                }

                else -> {
                    val text = if (value == "-" || value == "/dev/stdin") stdin else read(directory, value)
                    text?.let { Text("$name --body-file", it) }
                }
            }
        }
    }

    private fun glab(args: List<String>): List<Text> {
        val (noun, verb) = (args + listOf("", "")).let { it[0] to it[1] }
        if (noun !in setOf("mr", "issue") || verb !in GLAB_VERBS) return emptyList()
        return options(args.drop(2), GLAB_OPTIONS).map { (option, value) ->
            Text("glab $noun $verb --$option", value, markdown = option != "title")
        }
    }

    private fun push(args: List<String>): List<Text> {
        var index = 0
        while (index < args.size && args[index].startsWith("-")) index += if (args[index] in GIT_VALUED) 2 else 1
        if (args.getOrNull(index) != "push") return emptyList()
        return options(args.drop(index + 1), PUSH_OPTIONS).mapNotNull { (_, value) ->
            val key = value.substringBefore('=')
            if (key in MERGE_REQUEST && '=' in value) {
                Text("git push -o $key", value.substringAfter('='), markdown = key.endsWith("description"))
            } else {
                null
            }
        }
    }

    private fun options(
        args: List<String>,
        names: Map<String, String>
    ): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, String>>()
        var index = 0
        while (index < args.size && args[index] != "--") {
            val arg = args[index]
            val long = arg.startsWith("--") && '=' in arg
            val short = !arg.startsWith("--") && arg.length > 2 && arg.startsWith("-") && arg.take(2) in names
            when {
                arg in names && index + 1 < args.size -> {
                    found += names.getValue(arg) to args[index + 1]
                    index++
                }

                long && arg.substringBefore('=') in names -> {
                    found += names.getValue(arg.substringBefore('=')) to arg.substringAfter('=')
                }

                short -> {
                    found += names.getValue(arg.take(2)) to arg.drop(2).removePrefix("=")
                }
            }
            index++
        }
        return found
    }

    private fun read(
        directory: Path,
        argument: String
    ): String? {
        val file = resolve(directory, argument) ?: return null
        return runCatching {
            if (Files.isRegularFile(file) && Files.size(file) <= MAX_FILE) Files.readString(file) else null
        }.getOrNull()
    }

    private fun resolve(
        directory: Path,
        argument: String
    ): Path? {
        val home = System.getProperty("user.home")
        val expanded = if (argument == "~" || argument.startsWith("~/")) home + argument.substring(1) else argument
        return runCatching { directory.resolve(expanded).normalize() }.getOrNull()
    }

    private const val MAX_FILE = 1L shl 20
    private val GH_PR_VERBS = setOf("create", "edit", "comment", "review")
    private val GH_ISSUE_VERBS = setOf("create", "edit", "comment")
    private val GLAB_VERBS = setOf("create", "update", "note")
    private val GH_OPTIONS =
        mapOf(
            "--title" to "title",
            "-t" to "title",
            "--body" to "body",
            "-b" to "body",
            "--body-file" to "body-file",
            "-F" to "body-file"
        )
    private val GLAB_OPTIONS =
        mapOf(
            "--title" to "title",
            "-t" to "title",
            "--description" to "description",
            "-d" to "description",
            "--message" to "message",
            "-m" to "message"
        )
    private val PUSH_OPTIONS = mapOf("-o" to "option", "--push-option" to "option")
    private val GIT_VALUED = setOf("-C", "-c", "--git-dir", "--work-tree", "--namespace")
    private val MERGE_REQUEST = setOf("merge_request.title", "merge_request.description")
}
