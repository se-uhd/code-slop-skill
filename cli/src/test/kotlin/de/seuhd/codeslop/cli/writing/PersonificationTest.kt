package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.CatalogCheck
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** For each verb of a person (rule `no-personification`), the head noun of its subject and the list with that noun. */
class PersonificationTest {
    @TempDir
    private lateinit var dir: Path

    private val rule = WritingRule.of(Catalog.bundled).single { it.id == "no-personification" }

    private fun found(
        passages: List<Passage>,
        context: WritingContext = WritingContext()
    ): List<Pair<Int, Boolean>> =
        Writing(listOf(rule), context).findings(passages, Detection.entries.toSet()).map { it.line to it.candidate }

    private fun doc(text: String) = Sources.markdown("a.md", text.lines())

    @ParameterizedTest
    @ValueSource(
        strings = [
            "The daemon knows the queues of the host.",
            "The value wishes the reader a good day.",
            "The footer of a mail does not know the price.",
            "The values of the footer know the size.",
            "The 2 values know the size.",
            "The cache knew the size.",
            "The check can think about the order.",
            "Each record knows its owner.",
            "The decision record knows the option.",
            "The run wanted the lock.",
            "The retries remember the last token.",
            "Both kinds of values remember the token.",
            "The state also wants a reason.",
            "The setting silently forgets the token.",
            "Keep the option that the record chose.",
            "The update decided to keep it.",
            "This binding decides the order.",
            "The settings decide the order.",
            "Bindings decide their own limits.",
            "A setting does not decide the order.",
            "The value tried the old token.",
            "The footer names the price of the order.",
            "A setting says enabled.",
            "The footer named the price.",
            "Keep the price that the footer named.",
            "The value of the fresh job never told the reader.",
            "The footer names `price` as its key.",
            "The state lists nothing, and the cache names who locked the queue.",
            "The value calls the queue the main one.",
            "Keep the type that the schema value calls an integer.",
            "The footer and the value name the price.",
            "The setting that names the file stays.",
            "Changed values: The limit names who opened the queue.",
            "A ping of such a host on an old network names the queues.",
            "The users' footer names the price.",
            "The first footer names the price.",
            "The `x` footer names the price.",
            "The field `total` on the server names every queue.",
            "The setting names a folder that is large.",
            "A setting that names no queue is not read again.",
            "Keep the size that the cache knows.",
            "The cache knew about the size.",
            "The setting root names the file.",
            "The test double knows the order.",
            "The processes know the order.",
            "The process knows the order.",
            "The footer names the price when it is late.",
            "One footer names the price.",
            "Finally the footer names the price.",
            "Keep the totals that headers and the footer name in the mail.",
            "Keep the sizes that 2 values can know.",
            "The setting calls `ping` a tool.",
            "The setting calls it a tool.",
            "The setting tried cached tokens.",
            "The test knows the order.",
            "Setting roots name the files.",
            "The header `X-Total` names the sum.",
            "The setting says `enabled`.",
            "The record knows config/code.toml.",
            "The call knows the host.",
            "The footer of 1 names the price.",
            "The update names the owner.",
            "The decision record says that the hook blocks the push.",
            "The review record told the reader the result.",
            "Each record names its owner.",
            "The document says that the hook blocks the push.",
            "The paper argues that the tests are flaky.",
            "Keep the owners that the documents name in the list."
        ]
    )
    fun `a listed subject that cannot do the act of a verb of the mind, of a choice, or of speech gives a finding`(
        sentence: String
    ) {
        assertThat(found(doc(sentence))).containsExactly(1 to false)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "The maintainer knows the order.",
            "The repository decides the order, and the skill names the file.",
            "The notice names the reader.",
            "The parser names the file.",
            "The daemon decides the order.",
            "The run decides the order.",
            "The hook says that the push is blocked.",
            "The run tells the reader the result.",
            "The record lists the commits, and the document shows the order.",
            "The paper has six pages.",
            "Document the names of the queues.",
            "Keep the document names short.",
            "The file names are long.",
            "Read the reader names of the queue.",
            "Disk names, queue names, and model names stay.",
            "Read the file names `a` and `b`.",
            "The field names in the schema must be unique.",
            "The retry attempts in the log show the delay.",
            "Confirm that their queue names differ, and that the static notes come from the server.",
            "It knows the size.",
            "This names the file.",
            "That decides the order.",
            "A file named `cost.txt` stays.",
            "The value stored in the file stays.",
            "The values were named by the reader.",
            "The footer named to the list stays.",
            "The footer named.",
            "The footers name.",
            "The footers names the price.",
            "The footer name the price.",
            "Names the price.",
            "The footer, names the price.",
            "The footer can names the price.",
            "The footer - names the price.",
            "Keep the (footer names the price).",
            "The mail, footer names the price.",
            "Footer and the value name the price.",
            "The new names the price.",
            "The names decide the order.",
            "The oldest decides the order.",
            "The column Total names the sum of each row.",
            "The parameter base then names the mail, and the extra names that the list copies stay.",
            "The output of the linter names up to nine rules.",
            "The footer of the mail of the thread of the queue of the host names the price.",
            "A ping without the flag resets the total.",
            "The view then shows that the job waits.",
            "The value of the fresh job stores the total.",
            "Report a constraint that the repository can fix.",
            "The value changes the limit.",
            "`ping` says whether the job ran.",
            "In the end, Git knows the remote.",
            "GitHub knows the remote.",
            "Confirm that `ping` names no queue.",
            "Keep the kinds that config/code-slop.toml opts in to.",
            "Keep the calendar that the reader or the setting chose.",
            "What /archive chose for a mail stays.",
            "Its first `ping` knows the queue.",
            "Keep the counter that ping knows.",
            "Keep the counter that the ping names.",
            "The value calls the webhook.",
            "The value calls for a retry.",
            "The reload calls `close_all` and open_all.",
            "The value is said to be stale.",
            "Model states with the same label form one state.",
            "The hook that the worktrees share names one directory.",
            "The hook pre-push calls the copy.",
            "A string that the code shows keeps its words.",
            "This job alone sends the requests.",
            "A job with queue calls becomes the log.",
            "Two jobs with one queue call each start the run.",
            "The oldest notes by readers drop out, and the deferred calls ran first.",
            "The parser lets decide create the rows.",
            "The tool has no doubles that count calls, and a mutant that timed out names no test.",
            "The files that config/writing.toml names stay.",
            "Older ones name the tags, and a job with 21 queue calls took long.",
            "Read the new replies in a client.",
            "The allowlist names the paths, and the name is too long for what the plugin takes for a file name.",
            "The report of Gremlins.\n\nGremlins does not name the tests.",
            "The maintainer that works on the other plugins knew of the push.",
            "The maintainer who works on the other plugins knew of the push.",
            "Keep a failed queue call, and the counts that /archive refresh can tell.",
            "The row Disk layout asks for a clean install.",
            "The parser finds _@user_ in a text.",
            "A test calls `close`, and its teardown calls it again.",
            "The store gets its new column names when the parser reads it.",
            "The removal from a queue calls no hook, and the tests receive the ephemeral notes over the socket.",
            "Both kinds of rows mention the owners, and the files that it creates say the name.",
            "The default sync would call the `syncRow` method of the mapper.",
            "A note that is older than the state `draft` says `done`.",
            "A notice that the job makes up for after a pause says the days.",
            "An alias at the depth limit that names another alias goes to the reader.",
            "The setting names that the loader reads stay short.",
            "The footer names the client sends are lowercase, and the value names can change.",
            "The footer names there are examples, and the setting names here stay.",
            "The field (`total` names the queue) stays.",
            "The Cache knows the size.",
            "The index.html footer names the price.",
            "Two footer names `a` and `b` stay.",
            "The footer root names the file.",
            "The state check names the file.",
            "The value calls the old webhook.",
            "The setting calls `ping`, the tool that sends the mail.",
            "The setting calls the parser, the tool that sends the mail.",
            "The setting calls `ping` - the main tool.",
            "The view has the field names `a` and `b`.",
            "What it checks cannot know the size.",
            "The ping reply names the host.",
            "The settings name is unique.",
            "Each settings name in the file is unique.",
            "What the setting calls can know the size."
        ]
    )
    fun `a subject that can do the act or is in no list, a noun, a passive, and an act of a program give none`(
        sentence: String
    ) {
        assertThat(found(doc(sentence))).isEmpty()
    }

    @Test
    fun `each verb counts, and a sentence counts at the line where it starts`() {
        val comment = Passage(TextKind.COMMENT, "a.kt", 7, listOf("Reads the price. The", "footer knows the price."))

        assertThat(found(doc("The cache knew the size, and the parser thought it knew."))).containsExactly(
            1 to false,
            1 to false
        )
        assertThat(found(listOf(comment))).containsExactly(7 to false)
        assertThat(found(Sources.commit("c", "fix(order): keep the total\n\n- The footer knows the total price")))
            .containsExactly(3 to false)
    }

    @Test
    fun `a finding names the subject, the verb, and who can do its act`() {
        val speech = Writing(listOf(rule)).findings(doc("The footer names the price.")).single().message
        val mind = Writing(listOf(rule)).findings(doc("The cache knows the size.")).single().message

        assertThat(speech).contains("\"footer\"", "\"names\"", "a program").doesNotContain("a text")
        assertThat(mind).doesNotContain("a text", "a program")
    }

    @Test
    fun `the rule reads each kind of text`() {
        val passages = TextKind.entries.map { Passage(it, it.key, 1, listOf("The cache knows the size.")) }

        assertThat(Writing(listOf(rule)).findings(passages).map { it.path })
            .containsExactlyInAnyOrderElementsOf(TextKind.entries.map { it.key })
    }

    @Test
    fun `the nouns of a repository join the classes of the rule`() {
        val settings =
            Config(Toml.parse("[writing]\nthings = ['Widget']\nprograms = ['footer']\ntexts = ['notice']\n"))
        val context = WritingContext.of(settings, null)

        assertThat(found(doc("The footer decides the total price."), context)).isEmpty()
        assertThat(found(doc("The footer decides the total price."))).containsExactly(1 to false)
        assertThat(found(doc("The footer knows the total price."), context)).containsExactly(1 to false)
        assertThat(found(doc("The widget knows the queues."), context)).containsExactly(1 to false)
        assertThat(found(doc("The widget knows the queues."))).isEmpty()
        assertThat(found(doc("The footer names the price."), context)).isEmpty()
        assertThat(found(doc("The notice names the reader."), context)).containsExactly(1 to false)
        assertThat(found(doc("The notice names the reader."))).isEmpty()
        assertThat(WritingSettings.problems(settings.table("writing"), 35)).isEmpty()
        assertThat(WritingSettings.problems(Config(Toml.parse("[writing]\nthings = 'binding'\n")).table("writing"), 35))
            .hasSize(1)
    }

    @Test
    fun `the catalog check reports a class of verbs that the detector does not know`() {
        val plugin = dir.resolve("plugin")
        Files.createDirectories(plugin.resolve("rules"))
        Files.writeString(
            plugin.resolve("rules/writing.toml"),
            "[[rule]]\nid = \"no-personification\"\ntitle = \"A rule\"\ndetection = \"deterministic\"\n" +
                "detector = \"subjects\"\nchecked-by = [\"check-markdown\"]\nkinds = [\"doc\"]\n" +
                "verbs = { mind = [\"know\"], feeling = [\"love\"] }\n" +
                "examples = [{ kind = \"doc\", bad = \"The cache knows it.\", good = \"The user knows it.\" }]\n"
        )

        val violations =
            CatalogCheck(Resources(plugin), emptyList(), emptyList(), Languages.all).check(emptyMap()).violations

        assertThat(violations.map { it.message }.filter { it.startsWith("no-personification:") })
            .singleElement()
            .matches { "feeling" in it && "mind" !in it }
    }
}
