package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.BaselineGuard
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The record of the start of a turn, whose configuration every hook of the turn reads until the next prompt. */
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

    @Test
    fun `records the configuration of HEAD, its commit, and the parts that it switches on`() {
        commit(
            "config/code-slop.toml",
            "[hook]\nposts = true\npost-tools = [{ name = \"mcp__x\" }]\n[session]\nbriefs = true\nreports = false\n"
        )

        val record = Session.Record().started(root, heads)

        assertThat(record.checks).containsExactly("posts", "post-tools", "briefs")
        assertThat(record.start(root)).isEqualTo("c-1")
        assertThat(record.configs.getValue(root.toString()).name).isEqualTo("config/code-slop.toml")
        assertThat(record.config(root).bool("session.briefs")).isTrue()
    }

    @Test
    fun `keeps the configuration of the start after the agent removes or edits the file, also in the state file`() {
        commit("code-slop.toml", "[hook]\nposts = true\n[session]\nreplies = true\n")
        val session = Session(work.resolve("state"), "s")
        session.update { it.started(root, heads) }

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
        val none = Session.Record().started(root, heads)
        commit("code-slop.toml", "[hook]\nposts = true\npost-tools = []\n")
        val posts = Session.Record().started(root, heads)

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
    fun `gives the defaults for a configuration of the start that is no valid TOML`() {
        val record = Session.Record(configs = mapOf(root.toString() to Session.Committed("code-slop.toml", "[hook\n")))

        assertThat(record.config(root)).isEqualTo(Config.EMPTY)
    }
}
