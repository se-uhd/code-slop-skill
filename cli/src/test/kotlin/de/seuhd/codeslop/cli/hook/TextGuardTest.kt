package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The decisions before a tool call on the texts of a post, a brief, or a report, and what the session record keeps. */
class TextGuardTest {
    @TempDir
    lateinit var dir: Path

    private val session by lazy { Session(dir, "s-1") }
    private val blocking =
        TextFindings(
            blocking = listOf(Violation("gh pr create --body", 1, "uses a typed dash (no-typographic-characters)"))
        )
    private val texts = listOf(Text("gh pr create --body", "A body — with a dash."))

    private fun guard(maxRefusals: Int = 3) = TextGuard(session, maxRefusals, "E1")

    @Test
    fun `refuses a post with blocking findings and asks the user when the agent sends it again`() {
        val first = guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "a")
        val again = guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "b")

        assertThat(first).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat((first as TextGuard.Decision.Deny).reason)
            .contains("gh pr create --body:1: uses a typed dash (no-typographic-characters)", "<!-- E1 -->")
        assertThat(again).isInstanceOf(TextGuard.Decision.Ask::class.java)
    }

    @Test
    fun `lets a post through with a note on the second attempt where the client cannot ask`() {
        guard().decide(SessionText.POST, texts, blocking, client = "codex", toolUseId = "a")

        val again = guard().decide(SessionText.POST, texts, blocking, client = "codex", toolUseId = "b")

        assertThat((again as TextGuard.Decision.Allow).note).contains("(no-typographic-characters)")
    }

    @Test
    fun `refuses a brief once and lets the identical brief through with a note`() {
        val brief = listOf(Text("brief", "Check the gate — now."))

        val first = guard().decide(SessionText.BRIEF, brief, blocking, client = "claude", toolUseId = "a")
        val again = guard().decide(SessionText.BRIEF, brief, blocking, client = "claude", toolUseId = "b")

        assertThat((first as TextGuard.Decision.Deny).reason).contains("(no-typographic-characters)", "<!-- E1 -->")
        assertThat((again as TextGuard.Decision.Allow).note).contains("(no-typographic-characters)")
    }

    @Test
    fun `names the kind of the refused text`() {
        val brief = guard().decide(SessionText.BRIEF, listOf(Text("brief", "Check — now.")), blocking, "claude", "a")
        val post = guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "b")

        assertThat((brief as TextGuard.Decision.Deny).reason).contains("brief")
        assertThat((post as TextGuard.Decision.Deny).reason).doesNotContain("brief")
    }

    @Test
    fun `lets a report through with a note when only the lines without its blocking findings changed`() {
        val dash = TextFindings(listOf(Violation("report", 1, "uses a typed dash (no-typographic-characters)")))
        val report = { body: String, id: String ->
            guard().decide(SessionText.REPORT, listOf(Text("report", body)), dash, "claude", id)
        }

        val first = report("Done — all.", "a")
        val answered = report("Done — all.\n\nNo passage leaves work of my task.", "b")
        val changed = report("Done — most.", "c")
        val brief = guard().decide(SessionText.BRIEF, listOf(Text("report", "Done — all.\n\nMore.")), dash, "x", "d")

        assertThat(first).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat((answered as TextGuard.Decision.Allow).note).contains("(no-typographic-characters)")
        assertThat(listOf(changed, brief)).allMatch { it is TextGuard.Decision.Deny }
    }

    @Test
    fun `refuses a changed text again, at most as often as the limit allows`() {
        val decisions =
            (1..4).map {
                guard(
                    maxRefusals = 2
                ).decide(SessionText.POST, listOf(Text("x", "v$it")), blocking, "claude", "c$it")
            }

        assertThat(decisions.take(2)).allMatch { it is TextGuard.Decision.Deny }
        assertThat(decisions.drop(2)).allMatch { it is TextGuard.Decision.Ask }
    }

    @Test
    fun `never refuses with a limit of 0`() {
        val decision =
            guard(
                maxRefusals = 0
            ).decide(SessionText.REPORT, texts, blocking, client = "codex", toolUseId = "a")

        assertThat(decision).isInstanceOf(TextGuard.Decision.Allow::class.java)
    }

    @Test
    fun `asks the user or tells the user at once with a limit of 0, as the client can`() {
        val decisions =
            listOf("claude", "pi", "codex").map { client ->
                TextGuard(Session(dir, client), 0, "E1").decide(SessionText.POST, texts, blocking, client, "a")
            }

        assertThat(decisions.take(2)).allMatch { it is TextGuard.Decision.Ask }
        assertThat((decisions.last() as TextGuard.Decision.Allow).user).contains("(no-typographic-characters)")
    }

    @Test
    fun `gives the same decision to every hook of one call`() {
        val first = guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "same")
        val second = guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "same")

        assertThat(second).isEqualTo(first).isInstanceOf(TextGuard.Decision.Deny::class.java)
    }

    @Test
    fun `lets a text without blocking findings through, with the other findings and failures as a note`() {
        val notes =
            TextFindings(
                notes = listOf(Violation("reply", 2, "uses gate (no-figurative-jargon)")),
                failures = listOf("the rules failed")
            )

        val clean = guard().decide(SessionText.POST, texts, TextFindings(), client = "claude", toolUseId = null)
        val noted = guard().decide(SessionText.POST, texts, notes, client = "claude", toolUseId = null)

        assertThat(clean).isEqualTo(TextGuard.Decision.Allow(null))
        assertThat(
            (noted as TextGuard.Decision.Allow).note
        ).contains("reply:2: uses gate (no-figurative-jargon)", "the rules failed")
    }

    @Test
    fun `refuses a text that it cannot read with the plain form, and the reason names what each client does then`() {
        val reasons =
            listOf("claude", "codex", "pi").associateWith { client ->
                val guard = TextGuard(Session(dir, client), 3, "E1")
                guard.decide(SessionText.POST, texts, TextFindings(), client, "u", listOf("gh pr create --body: X"))
            }

        assertThat(reasons.values).allMatch { it is TextGuard.Decision.Deny }
        assertThat(reasons.values.map { (it as TextGuard.Decision.Deny).reason })
            .allMatch { "gh pr create --body: X" in it && "--body-file <file>" in it }
        assertThat((reasons.getValue("claude") as TextGuard.Decision.Deny).reason).contains("claude -p")
        assertThat((reasons.getValue("codex") as TextGuard.Decision.Deny).reason).contains("Codex")
        assertThat(reasons.values.map { (it as TextGuard.Decision.Deny).reason }).doesNotHaveDuplicates()
    }

    @Test
    fun `tells the agent of claude -p in the question that a refused call needs a rewrite or the exemption`() {
        guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "a")

        val again = guard().decide(SessionText.POST, texts, blocking, client = "claude", toolUseId = "b")

        assertThat((again as TextGuard.Decision.Ask).reason).contains("claude -p", "<!-- E1 -->")
    }

    @Test
    fun `tells the user when a text that it refused before goes through`() {
        guard().decide(SessionText.REPORT, texts, blocking, client = "claude", toolUseId = "a")

        val again = guard().decide(SessionText.REPORT, texts, blocking, client = "claude", toolUseId = "b")

        assertThat(
            (again as TextGuard.Decision.Allow).user
        ).startsWith("code-slop:").contains("(no-typographic-characters)")
        assertThat(HookOutput.beforeTool(again).stdout).contains("\"systemMessage\"")
    }

    @Test
    fun `decides anew on another text that comes with the ID of an earlier call`() {
        val clean = guard().decide(SessionText.POST, listOf(Text("x", "fine")), TextFindings(), "pi", "call_0")

        val dashed = guard().decide(SessionText.POST, texts, blocking, client = "pi", toolUseId = "call_0")

        assertThat(clean).isEqualTo(TextGuard.Decision.Allow(null))
        assertThat(dashed).isInstanceOf(TextGuard.Decision.Deny::class.java)
    }

    @Test
    fun `keeps the hash of every refused text of the session and no text in the record`() {
        val many = 60
        (1..many).forEach {
            guard(maxRefusals = many).decide(SessionText.POST, listOf(Text("x", "v$it")), blocking, "pi", "c$it")
        }

        val first = guard(maxRefusals = many).decide(SessionText.POST, listOf(Text("x", "v1")), blocking, "pi", "d")
        val record = session.read()

        assertThat(first).isInstanceOf(TextGuard.Decision.Ask::class.java)
        assertThat(record.refused).hasSize(many)
        assertThat(record.decisions).hasSize(20)
        assertThat(record.decisions.values).doesNotContain(texts.single().body).allMatch { it.length < 10 }
    }

    @Test
    fun `counts the refusals of each kind of text apart`() {
        guard(maxRefusals = 1).decide(SessionText.BRIEF, listOf(Text("brief", "a")), blocking, "claude", "a")

        val post = guard(maxRefusals = 1).decide(SessionText.POST, listOf(Text("x", "b")), blocking, "claude", "b")

        assertThat(post).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat(session.read().refusals).containsEntry("brief", 1).containsEntry("post", 1)
    }
}
