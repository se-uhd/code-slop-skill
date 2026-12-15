package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path
import java.util.ServiceLoader

/** A kind of text that the hooks check in a session and that is not a file in the repository. */
enum class SessionText(
    val key: String,
    /** The noun for a text of this kind in hook messages. */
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
 * One text to check. [label] holds the name of its source, such as `gh pr create --body`, and [markdown] is false for
 * plain text, such as the title of a pull request.
 */
data class Text(
    val label: String,
    val body: String,
    val markdown: Boolean = true
)

/**
 * The writing rule findings in texts. [blocking] holds the findings of rules that may block a text of its kind, and
 * [notes] the findings of the other deterministic rules, which the agent gets only as a note. [failures] holds why the
 * rules could not run. [deferred] holds the `no-deferred-work` findings, which `[session] deferred-work` turns on, also
 * when the other rules for reports and replies are off. The hooks ask the agent about these passages. In the answer,
 * they skip the passages in [reasons], in which the agent names why a step waits (ADR 019).
 */
data class TextFindings(
    val blocking: List<Violation> = emptyList(),
    val notes: List<Violation> = emptyList(),
    val failures: List<String> = emptyList(),
    val deferred: List<Violation> = emptyList(),
    val reasons: List<Violation> = emptyList()
)

/**
 * The deterministic writing rules for texts of a [SessionText] kind, which the hooks and `check-text` apply.
 * `docs/design.md` describes which rules apply to each kind and which of them block. The implementation is a service
 * with a constructor without parameters, so that the hooks do not depend on the writing rules package.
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
         * The writing rules that the jar registers as a service in
         * `META-INF/services/de.seuhd.codeslop.cli.hook.TextRules`, or [NONE] when the jar registers none.
         */
        val bundled: TextRules by lazy {
            ServiceLoader.load(TextRules::class.java, TextRules::class.java.classLoader).firstOrNull() ?: NONE
        }
    }
}
