package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.BaselineGuard
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The session record from the start of a turn, with the configuration that every hook reads until the next prompt. */
class SessionRecordTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val root by lazy { repository.root }
    private val heads by lazy { mapOf(root.toString() to "c-1") }

    private fun commit(
        path: String,
        text: String
    ) {
        repository.write(path, text)
        repository.commit()
    }

    // ADR-016 the record at a prompt, which decides once whether the push guard applies to the turn
    private fun prompted(record: Session.Record = Session.Record()): Session.Record {
        val file = ReviewRequirement.committedFile(root, "HEAD")
        return record.started(root, heads, ReviewHooks.applies(root, file), file)
    }

    @Test
    fun `records the configuration of HEAD, its commit, and the checks that it switches on`() {
        commit(
            "config/code-slop.toml",
            "[hook]\nposts = true\npost-tools = [{ name = \"mcp__x\" }]\n[session]\nbriefs = true\nreports = false\n"
        )

        val record = prompted()

        assertThat(record.checks).containsExactly("posts", "post-tools", "briefs")
        assertThat(record.start(root)).isEqualTo("c-1")
        assertThat(record.configs.getValue(root.toString()).name).isEqualTo("config/code-slop.toml")
        assertThat(record.config(root).bool("session.briefs")).isTrue()
    }

    @Test
    fun `records neither posts nor post-tools while the posts are off`() {
        commit("code-slop.toml", "[hook]\nposts = false\npost-tools = [{ name = \"x\" }]\n[session]\nbriefs = true\n")

        val record = prompted()

        assertThat(record.checks).containsExactly("briefs")
    }

    @Test
    fun `keeps the configuration of the start after the agent removes or edits the file, also in the state file`() {
        commit("code-slop.toml", "[hook]\nposts = true\n[session]\nreplies = true\n")
        val session = Session(work.resolve("state"), "s")
        session.start { prompted(it) }

        Files.delete(root.resolve("code-slop.toml"))
        repository.commit()
        repository.write(".code-slop.toml", "[hook]\nposts = false\n")
        val record = session.read()

        assertThat(record.checks).containsExactly("posts", "replies")
        assertThat(record.starts).isEqualTo(heads)
        assertThat(record.config(root).bool("hook.posts")).isTrue()
        assertThat(Config.committed(root).bool("hook.posts")).isNull()
    }

    @Test
    fun `switches nothing on for a start without a configuration, and for posts without tools only the posts`() {
        repository.write("README.md", "x\n")
        repository.commit()
        val none = prompted()
        commit("code-slop.toml", "[hook]\nposts = true\npost-tools = []\n")
        val posts = prompted()

        assertThat(none.config(root)).isEqualTo(Config.EMPTY)
        assertThat(none.checks).isEmpty()
        assertThat(posts.checks).containsExactly("posts")
    }

    @Test
    fun `reads HEAD without a record of the start, and the commit of the start for another worktree`() {
        commit("code-slop.toml", "[session]\nreplies = true\n")
        val first = repository.git("rev-parse", "HEAD")
        commit("code-slop.toml", "[session]\nreplies = false\n")
        val other = work.resolve("other")

        val record = Session.Record(starts = mapOf(other.toString() to first))

        assertThat(Session.Record().config(root).bool("session.replies")).isFalse()
        assertThat(record.config(root).bool("session.replies")).isFalse()
        assertThat(
            Session.Record(starts = mapOf(root.toString() to first)).config(root).bool("session.replies")
        ).isTrue()
    }

    @Test
    fun `keeps whether code-slop was set up at the start, and takes a baseline without the field as set up`() {
        val dir = Files.createDirectories(work.resolve("state"))
        val session = Session(dir, "s")
        val before = BaselineGuard.State("c-1", "baseline.tsv", null, adopted = false)
        session.update { it.copy(baselines = mapOf("a" to before)) }
        Files.writeString(
            dir.resolve("session-t.json"),
            """{"baselines": {"b": {"commit": "c-2", "path": "baseline.tsv", "text": "x"}}}"""
        )

        assertThat(session.read().baselines).isEqualTo(mapOf("a" to before))
        assertThat(
            Session(dir, "t")
                .read()
                .baselines
                .getValue("b")
                .adopted
        ).isTrue()
    }

    @Test
    fun `reads the fields of the start from a state file and leaves out those of the wrong type`() {
        val dir = Files.createDirectories(work.resolve("state"))
        Files.writeString(
            dir.resolve("session-s.json"),
            """{"starts": {"a": 1, "b": "c"}, "configs": {"a": 5, "b": {"name": 3, "text": "x"}},""" +
                """ "checks": ["posts", 1], "decisions": {"k": 2, "m": "deny"}}"""
        )

        val record = Session(dir, "s").read()

        assertThat(record.starts).isEqualTo(mapOf("b" to "c"))
        assertThat(record.configs).isEqualTo(mapOf("b" to Session.Committed(null, "x")))
        assertThat(record.checks).containsExactly("posts")
        assertThat(record.decisions).isEqualTo(mapOf("m" to "deny"))
    }

    @Test
    fun `keeps the configuration of the start with a value of the wrong type, and leaves only that check off`() {
        commit("code-slop.toml", "[review]\nrequired = \"true\"\n[session]\nbriefs = true\nreplies = 1\n")

        val record = prompted()

        assertThat(record.configs.getValue(root.toString()).text).contains("required = \"true\"")
        assertThat(record.checks).containsExactly("briefs", Session.REVIEW_CHECK)
    }

    @Test
    fun `lists the check review where the default branch of a remote requires the records or the start is no TOML`() {
        repository.git("remote", "add", "origin", work.resolve("remote.git").toString())
        commit("code-slop.toml", "[review]\nrequired = true\n")
        repository.git("update-ref", "refs/remotes/origin/main", "HEAD")
        commit("code-slop.toml", "[review]\nrequired = false\n")
        val old = prompted().checks
        repository.git("update-ref", "-d", "refs/remotes/origin/main")
        val off = prompted().checks
        commit("code-slop.toml", "[review\n")
        val unparsed = prompted().checks

        assertThat(listOf(old, off, unparsed))
            .containsExactly(listOf(Session.REVIEW_CHECK), emptyList(), listOf(Session.REVIEW_CHECK))
    }

    @Test
    fun `keeps a configuration of the start that Git cannot read as unreadable, which turns the check review on`() {
        commit("code-slop.toml", "[session]\nbriefs = true\n")
        val session = Session(work.resolve("state"), "s")

        val unreadable = Session.Committed.UNREADABLE
        session.start { it.started(root, heads, ReviewHooks.applies(root, unreadable), unreadable) }
        val record = session.read()

        assertThat(record.configs.getValue(root.toString())).isEqualTo(Session.Committed.UNREADABLE)
        assertThat(record.checks).containsExactly(Session.REVIEW_CHECK)
        assertThat(record.config(root)).isSameAs(Config.UNREADABLE)
    }

    @Test
    fun `writes the checks of HEAD into a record that a hook creates outside a prompt, and keeps them until one`() {
        commit("code-slop.toml", "[review]\nrequired = true\n[session]\nbriefs = true\n")
        val session = Worktrees(null).session(root, "s")

        session.update { it.copy(touched = listOf("a.kt")) }
        commit("code-slop.toml", "[review]\nrequired = false\n")
        session.update { it.copy(touched = listOf("b.kt")) }
        val created = session.read().checks
        session.start { prompted(it) }

        assertThat(created).containsExactly("briefs", "review")
        assertThat(session.read().checks).isEmpty()
    }

    @Test
    fun `marks the session unguarded for the launcher, and deletes the mark where the guard applies`() {
        val dir = work.resolve("state")
        val mark = dir.resolve("session-s.unguarded")

        Session(dir, "s").mark(false)
        val marked = Files.exists(mark)
        Session(dir, "s").mark(false)
        val again = Files.exists(mark)
        Session(dir, "s").mark(true)

        assertThat(listOf(marked, again)).containsOnly(true)
        assertThat(mark).doesNotExist()
    }

    @Test
    fun `names the files of a session without an ID or with an empty one default`() {
        val names = listOf(null, "", "a b/c", "x".repeat(100)).map(Session::name)

        assertThat(names).containsExactly("default", "default", "a_b_c", "x".repeat(80))
    }

    @Test
    fun `gives the defaults for a configuration of the start that is no valid TOML`() {
        val record = Session.Record(configs = mapOf(root.toString() to Session.Committed("code-slop.toml", "[hook\n")))

        assertThat(record.config(root)).isSameAs(Config.INVALID)
        assertThat(record.config(root).values).isEmpty()
    }
}
