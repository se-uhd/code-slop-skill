package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Copies the writing rules that `config/writing-rules.toml` selects from ai-slop. [source] holds the files of ai-slop
 * at the pinned commit, which the build downloads and verifies with checksums. Each subset becomes one Markdown file
 * with the reason for each rule, and each `copy` entry copies a whole file. [check] fails when a generated file no
 * longer matches what [render] makes of the source.
 */
class WritingRulesSync(
    private val root: Path,
    private val source: Path
) {
    private val config: Config by lazy {
        val file = RepositoryPaths.resolve(root, CONFIG, "the selection")
        Config(if (file.isRegularFile()) Toml.parse(file.readText()) else emptyMap(), file)
    }
    private val target: String by lazy { config.string("source.target") ?: DEFAULT_TARGET }
    private val copyTarget: (Config) -> String = { copy ->
        "$target/${copy.string("target") ?: copy.string("file").orEmpty().substringAfterLast('/')}"
    }
    private val subsetTarget: (Config) -> String = { subset ->
        "$target/${subset.string("target") ?: "${subset.string("name")}.md"}"
    }

    /** The generated files by their path relative to the root, and the problems in the selection. */
    fun render(): Pair<Map<String, String>, List<Violation>> {
        val problems = mutableListOf<Violation>()
        val label = config.string("source.version").orEmpty()
        if (!VERSION.matches(label)) {
            problems +=
                Violation(
                    CONFIG,
                    null,
                    "names the version \"$label\", which is no version of ai-slop such as 2026-11_rev10"
                )
        }
        val files = linkedMapOf<String, String>()
        for (copy in config.tables("copy")) {
            val from = copy.string("file").orEmpty()
            val text = read(from)
            if (text == null) {
                problems += missing(from)
                continue
            }
            files[copyTarget(copy)] = copied(from, text)
        }
        for (subset in config.tables("subset")) {
            val layers = subset.strings("layers").orEmpty()
            val texts = layers.associateWith(::read)
            layers.filter { texts[it] == null }.forEach { problems += missing(it) }
            val rules = texts.values.filterNotNull().flatMap(LayerRules::parse)
            val selected = subset.tables("rule")
            val known = rules.map { it.id }.toSet()
            selected.map { it.string("id").orEmpty() }.let { ids ->
                ids.filter { it !in known && texts.values.none { text -> text == null } }.forEach {
                    problems += Violation(CONFIG, null, "selects $it, which no layer of ${version()} defines")
                }
                ids.groupBy { it }.filterValues { it.size > 1 }.keys.forEach {
                    problems += Violation(CONFIG, null, "selects $it more than once")
                }
            }
            val reasons = selected.associate { it.string("id").orEmpty() to it.string("reason").orEmpty() }
            selected.filter { it.string("reason").isNullOrBlank() }.forEach {
                problems += Violation(CONFIG, null, "selects ${it.string("id")} without a reason")
            }
            files[subsetTarget(subset)] = subsetText(subset, layers, texts, rules.filter { it.id in reasons }, reasons)
        }
        return files to problems
    }

    /** Writes the generated files, and fails without writing when the selection has a problem. */
    fun write(): CheckResult {
        val (files, problems) = render()
        if (problems.isNotEmpty()) return CheckResult(problems)
        files.forEach { (path, text) -> RepositoryPaths.write(RepositoryPaths.resolve(root, path, CONFIG), text) }
        return CheckResult(violations = stale())
    }

    /** Compares the generated files with the files in the repository. */
    fun check(): CheckResult {
        val (files, problems) = render()
        val differ =
            files.mapNotNull { (path, text) ->
                val file = RepositoryPaths.resolve(root, path, CONFIG)
                val actual = if (file.isRegularFile()) file.readText() else null
                Violation(path, null, "no longer matches the selected rules of ${version()}. $FIX").takeIf {
                    actual != text
                }
            }
        return CheckResult(
            buildList {
                addAll(problems)
                addAll(differ)
                addAll(stale())
            }
        )
    }

    private fun stale(): List<Violation> {
        val paths = config.tables("copy").map(copyTarget).toSet() + config.tables("subset").map(subsetTarget)
        val dir = RepositoryPaths.resolve(root, target, CONFIG)
        if (!Files.isDirectory(dir)) return emptyList()
        return dir
            .listDirectoryEntries()
            .map { "$target/${it.name}" }
            .filter { it !in paths }
            .sorted()
            .map { Violation(it, null, "is no file of $CONFIG. Delete it, or select it there.") }
    }

    private fun read(path: String): String? {
        if (!Files.isDirectory(source)) return null
        val file = RepositoryPaths.resolve(source, path, "the source of $CONFIG")
        return if (file.isRegularFile()) file.readText() else null
    }

    private fun missing(path: String) = Violation(CONFIG, null, "names $path, which the source of ${version()} lacks")

    private fun version(): String = "${config.string("source.repository")} ${config.string("source.version")}"

    private fun origin(files: List<Pair<String, String>>): List<String> {
        val commit = config.string("source.commit").orEmpty().take(SHORT_SHA)
        val sources = files.joinToString(", ") { (path, text) -> "`$path` (sha256 ${sha256(text).take(SHORT_SHA)})" }
        return buildList {
            addAll(
                wrapMarkdown(
                    "Generated by `gradle syncWritingRules` from ${version()} (commit $commit), $sources, with the " +
                        "selection of `$CONFIG`. `gradle check` fails when this file no longer matches the selected " +
                        "rules of that version, so change the selection instead of this file."
                )
            )
            add("")
            add(EXEMPTION)
        }
    }

    private fun copied(
        path: String,
        text: String
    ): String {
        val lines = text.lines()
        val title = lines.indexOfFirst { it.startsWith("# ") }
        val head = lines.take(title + 1)
        return buildList {
            addAll(head)
            add("")
            addAll(origin(listOf(path to text)))
            addAll(lines.drop(title + 1))
        }.joinToString("\n")
    }

    private fun subsetText(
        subset: Config,
        layers: List<String>,
        texts: Map<String, String?>,
        rules: List<LayerRule>,
        reasons: Map<String, String>
    ): String {
        val out = mutableListOf("# ${subset.string("title").orEmpty()}", "")
        out += origin(layers.mapNotNull { path -> texts[path]?.let { path to it } })
        subset.string("scope")?.let { out += listOf("") + wrapMarkdown(it) }
        var section: String? = null
        for (rule in rules) {
            if (rule.section != section) {
                section = rule.section
                out += listOf("", "## $section")
            }
            out += listOf("", "### ${rule.title} (`${rule.id}`)", "")
            out += wrapMarkdown("Selected: ${reasons[rule.id].orEmpty()}")
            out += ""
            out += body(rule.text)
        }
        return out.joinToString("\n", postfix = "\n")
    }

    private fun body(text: List<String>): List<String> =
        text.flatMap { line ->
            val lead = line.takeWhile { it == ' ' }
            val item = ITEM.find(line.drop(lead.length))
            when {
                line.isBlank() -> listOf("")
                line.trimStart().startsWith("|") -> listOf(line)
                item != null -> wrapMarkdown(line, indent = lead + " ".repeat(item.value.length))
                else -> wrapMarkdown(line, indent = lead)
            }
        }

    companion object {
        const val CONFIG = "config/writing-rules.toml"
        const val DEFAULT_TARGET = "plugins/code-slop/rules/ai-slop"
        private const val SHORT_SHA = 12
        private const val FIX = "Run gradle syncWritingRules."
        private const val EXEMPTION =
            "<!-- code-slop: allow-file no-avoided-words-in-markdown the rules quote the words that they replace -->"
        private val ITEM = Regex("""^(?:[-*+]|\d+[.)]) """)
        private val VERSION = Regex("""\d{4}-\d{2}(?:_rev\d+)?""")

        fun sha256(text: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
