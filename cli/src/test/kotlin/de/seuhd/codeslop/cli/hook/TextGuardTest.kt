package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Violation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class TextGuardTest {
    @TempDir
    lateinit var dir: Path

    private val session by lazy { Session(dir, "s-1") }
    private val blocking =
        TextFindings(blocking = listOf(Violation("gh pr create --body", 1, "uses a typed dash (W1)")))
    private val texts = listOf(Text("gh pr create --body", "A body — with a dash."))

    private fun guard(maxRefusals: Int = 3) = TextGuard(session, maxRefusals, "E1")

    @Test
    fun `refuses a post with blocking findings and asks the user when the agent sends it again`() {
        val first = guard().decide(SessionText.POST, texts, blocking, canAsk = true, toolUseId = "a")
        val again = guard().decide(SessionText.POST, texts, blocking, canAsk = true, toolUseId = "b")

        assertThat(first).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat((first as TextGuard.Decision.Deny).reason)
            .contains("gh pr create --body:1: uses a typed dash (W1)", "<!-- E1 -->")
        assertThat(again).isInstanceOf(TextGuard.Decision.Ask::class.java)
    }

    @Test
    fun `lets a post through with a note on the second attempt where the client cannot ask`() {
        guard().decide(SessionText.POST, texts, blocking, canAsk = false, toolUseId = "a")

        val again = guard().decide(SessionText.POST, texts, blocking, canAsk = false, toolUseId = "b")

        assertThat((again as TextGuard.Decision.Allow).note).contains("(W1)")
    }

    @Test
    fun `refuses a brief once and lets the identical brief through with a note`() {
        val brief = listOf(Text("brief", "Check the gate — now."))

        val first = guard().decide(SessionText.BRIEF, brief, blocking, canAsk = true, toolUseId = "a")
        val again = guard().decide(SessionText.BRIEF, brief, blocking, canAsk = true, toolUseId = "b")

        assertThat((first as TextGuard.Decision.Deny).reason).contains("(W1)", "<!-- E1 -->")
        assertThat((again as TextGuard.Decision.Allow).note).contains("(W1)")
    }

    @Test
    fun `refuses a changed text again, at most as often as the limit allows`() {
        val decisions =
            (1..4).map {
                guard(
                    maxRefusals = 2
                ).decide(SessionText.POST, listOf(Text("x", "v$it")), blocking, true, "c$it")
            }

        assertThat(decisions.take(2)).allMatch { it is TextGuard.Decision.Deny }
        assertThat(decisions.drop(2)).allMatch { it is TextGuard.Decision.Ask }
    }

    @Test
    fun `never refuses with a limit of 0`() {
        val decision =
            guard(
                maxRefusals = 0
            ).decide(SessionText.REPORT, texts, blocking, canAsk = false, toolUseId = "a")

        assertThat(decision).isInstanceOf(TextGuard.Decision.Allow::class.java)
    }

    @Test
    fun `gives the same decision to every hook of one call`() {
        val first = guard().decide(SessionText.POST, texts, blocking, canAsk = true, toolUseId = "same")
        val second = guard().decide(SessionText.POST, texts, blocking, canAsk = true, toolUseId = "same")

        assertThat(second).isEqualTo(first).isInstanceOf(TextGuard.Decision.Deny::class.java)
    }

    @Test
    fun `lets a text without blocking findings through, with the other findings and failures as a note`() {
        val notes =
            TextFindings(
                notes = listOf(Violation("reply", 2, "uses gate (W22)")),
                failures = listOf("the rules failed")
            )

        val clean = guard().decide(SessionText.POST, texts, TextFindings(), canAsk = true, toolUseId = null)
        val noted = guard().decide(SessionText.POST, texts, notes, canAsk = true, toolUseId = null)

        assertThat(clean).isEqualTo(TextGuard.Decision.Allow(null))
        assertThat((noted as TextGuard.Decision.Allow).note).contains("reply:2: uses gate (W22)", "the rules failed")
    }

    @Test
    fun `counts the refusals of each kind of text apart`() {
        guard(maxRefusals = 1).decide(SessionText.BRIEF, listOf(Text("brief", "a")), blocking, true, "a")

        val post = guard(maxRefusals = 1).decide(SessionText.POST, listOf(Text("x", "b")), blocking, true, "b")

        assertThat(post).isInstanceOf(TextGuard.Decision.Deny::class.java)
        assertThat(session.read().refusals).containsEntry("brief", 1).containsEntry("post", 1)
    }
}
