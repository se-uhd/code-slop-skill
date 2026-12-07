package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path
import java.util.ServiceLoader

/** A kind of text that the hooks check and that no file of the repository holds. */
enum class SessionText(
    val key: String,
    /** What the messages of the hook call a text of this kind. */
    val noun: String
) {
    /** A text that a tool call posts where others read it: a pull request, an issue, a comment, or a chat message. */
    POST("post", "text"),

    /** The brief of a subagent, or a message to one. */
    BRIEF("brief", "brief"),

    /** The final report of a subagent. */
    REPORT("report", "report"),

    /** A reply of the agent to the user. */
    REPLY("reply", "reply")
}

/**
 * One text to check: [label] names where it comes from, such as `gh pr create --body`, and [markdown] tells whether it
 * is Markdown, which the title of a pull request is not.
 */
data class Text(
    val label: String,
    val body: String,
    val markdown: Boolean = true
)

/**
 * What the writing rules find in texts. [blocking] holds the findings of the rules that may block a text of its kind,
 * and [notes] those of the other deterministic rules, which reach the agent only as a note. [failures] holds the
 * reasons why the rules could not run. [deferred] holds the findings of `no-deferred-work`, which `[session]
 * deferred-work` switches on: the passages that the hooks ask the agent about, also where the other rules of a report
 * and a reply are off. [reasons] holds those of them that name why a step waits, which an answer skips (ADR 019).
 */
data class TextFindings(
    val blocking: List<Violation> = emptyList(),
    val notes: List<Violation> = emptyList(),
    val failures: List<String> = emptyList(),
    val deferred: List<Violation> = emptyList(),
    val reasons: List<Violation> = emptyList()
)

/**
 * The deterministic writing rules for the texts of a [SessionText] kind, which `check-text` applies on the command
 * line. `docs/design.md` describes which rules apply to which kind and which of them block. The implementation is a
 * service with a constructor without parameters, so that the hooks do not depend on the package of the writing rules.
 */
fun interface TextRules {
    fun check(
        root: Path,
        config: Config,
        kind: SessionText,
        texts: List<Text>
    ): TextFindings

    companion object {
        private val NONE: TextRules = TextRules { _, _, _, _ -> TextFindings() }

        /**
         * The implementation that the jar registers as a service in
         * `META-INF/services/de.seuhd.codeslop.cli.hook.TextRules`, the writing rules, or [NONE] without one.
         */
        val bundled: TextRules by lazy {
            ServiceLoader.load(TextRules::class.java, TextRules::class.java.classLoader).firstOrNull() ?: NONE
        }
    }
}
