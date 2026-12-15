package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.UsageException
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.vendor.JarPin
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/**
 * The command lines of `review-record` and `check-review`, with the lines that Git passes to the `pre-push` hook. Each
 * record comes from a pi session, so it is unwitnessed.
 */
class ReviewCommandsTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }

    private fun run(
        vararg args: String,
        input: String = "",
        env: Map<String, String> = emptyMap()
    ): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val terminal =
            Terminal(PrintStream(out), PrintStream(err), reviews.root, ByteArrayInputStream(input.toByteArray()))
        val code =
            if (args.first() == "review-record") {
                ReviewCommands.record(terminal, args.drop(1), env = env)
            } else {
                ReviewCommands.check(terminal, args.drop(1), env = env)
            }
        return Triple(code, out.toString().trim(), err.toString())
    }

    @Test
    fun `prints the ID of a new record, and the check of the range passes with it`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val report = reviews.report("full", "F1 minor src/app.sh:1 open")

        val unchecked = run("check-review", "$base..$head")
        val plan = run("review-record", "--plan", "--base", base, "--head", head)
        val (code, id, _) =
            run(
                "review-record",
                "--report",
                report,
                "--base",
                base,
                "--head",
                head,
                "--kind",
                "full",
                "--run",
                "r1",
                env = Reviews.UNWITNESSED
            )
        val open = run("check-review", "$base..$head")
        val accepted = run("review-record", "--accepted", id, "F1", "the cost is too high")
        val agent = mapOf(WitnessCheck.CLAUDE_SESSION to "s-1")
        val inSession =
            run("review-record", "--accepted", id, "F1", "the cost is too high", "--maintainer", env = agent)
        val maintainer = run("review-record", "--accepted", id, "F1", "the cost is too high", "--maintainer")
        val closed = run("check-review", "$base..$head")

        assertThat(plan.second.lines()).contains("target: $head", "lines: 2", "kind: short")
        assertThat(unchecked.first).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(id).isEqualTo("${reviews.tree(base)}-${reviews.tree(head)}")
        assertThat(open.third).contains("F1")
        assertThat(accepted.first).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(listOf(accepted, inSession)).allSatisfy {
            assertThat(it.first).isEqualTo(CheckResult.EXIT_VIOLATIONS)
            assertThat(it.third).contains("F1").doesNotContain("--maintainer")
        }
        assertThat(maintainer.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(closed.first).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    private fun pin(
        checksum: String,
        version: String = "2027-01"
    ) = reviews.commit(
        "mise.toml",
        "[tools]\n\"http:code-slop-cli\" = { version = \"$version\", checksum = \"sha256:$checksum\" }\n"
    )

    private fun installed(version: String = "2027-01"): Path {
        val jar = work.resolve("mise/installs/http-code-slop-cli/$version/code-slop-cli-$version.jar")
        Files.createDirectories(jar.parent)
        JarOutputStream(Files.newOutputStream(jar), manifestOfTheseClasses()).close()
        return jar
    }

    @Test
    fun `runs the jar that the commit of the remote pins, and fails when that jar is missing`() {
        val bare = reviews.remote()
        val data = work.resolve("mise")
        val head = pin(JarPin.sha256(installed()))
        reviews.repository.git("push", "-q", "origin", "main")
        val next = reviews.commit("src/app.sh", "echo two\n")
        val line = "refs/heads/main $next refs/heads/main $head\n"

        val delegated =
            run(
                "check-review",
                "--pre-push",
                "origin",
                bare.toString(),
                input = line,
                env =
                    mapOf("MISE_DATA_DIR" to data.toString())
            )
        val missing = run("check-review", "--pre-push", "origin", bare.toString(), input = line)

        assertThat(delegated.first).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(delegated.third).contains("jar")
        assertThat(missing.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(missing.third).contains("2027-01")
    }

    @Test
    fun `passes a push with a note when the remote pins a release before check-review, as in a consumer update`() {
        val bare = reviews.remote()
        val old = pin(JarPin.sha256(installed("2026-12_rev2")), "2026-12_rev2")
        reviews.repository.git("push", "-q", "origin", "main")
        val update = pin("1".repeat(64), "2026-12_rev3")
        val line = "refs/heads/main $update refs/heads/main $old\n"
        val env = mapOf("MISE_DATA_DIR" to work.resolve("mise").toString())

        val push = run("check-review", "--pre-push", "origin", bare.toString(), input = line, env = env)

        assertThat(push.first).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(push.second).contains("2026-12_rev2", PinnedJar.FIRST_CHECK_REVIEW, "refs/heads/main")
    }

    @Test
    fun `takes the jar that the configuration of each ref pins, not the one of the first ref`() {
        val bare = reviews.remote()
        val current = pin("0".repeat(64), BuildVersion.CURRENT)
        reviews.repository.git("push", "-q", "origin", "main")
        reviews.repository.git("switch", "-q", "-c", "release")
        val pinned = pin("1".repeat(64))
        reviews.repository.git("push", "-q", "origin", "release")
        val next = reviews.commit("src/app.sh", "echo two\n")
        val lines =
            "refs/heads/main $next refs/heads/main $current\nrefs/heads/release $next refs/heads/release $pinned\n"
        val env = mapOf("MISE_DATA_DIR" to work.resolve("mise").toString())

        val push = run("check-review", "--pre-push", "origin", bare.toString(), input = lines, env = env)

        assertThat(push.first).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(push.third.lines().filter { "refs/heads/" in it || "2027-01" in it })
            .anyMatch { it.startsWith("refs/heads/main:") && next.take(12) in it }
            .anyMatch { "2027-01" in it }
            .noneMatch { it.startsWith("refs/heads/release:") }
    }

    private fun manifestOfTheseClasses(): Manifest =
        Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes[Attributes.Name.MAIN_CLASS] = "de.seuhd.codeslop.cli.MainKt"
            mainAttributes[Attributes.Name.CLASS_PATH] =
                System
                    .getProperty(
                        "java.class.path"
                    ).split(File.pathSeparator)
                    .joinToString(" ") { File(it).toURI().toString() }
        }

    @Test
    fun `reads the refs of a push on stdin, and refuses arguments that do not name a range`() {
        val bare = reviews.remote()
        val head = reviews.head()

        val push =
            run(
                "check-review",
                "--pre-push",
                "origin",
                bare.toString(),
                input = "refs/heads/main $head refs/heads/main ${"0".repeat(40)}\n"
            )

        assertThat(push.first).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(push.third).contains(head.take(12))
        val empty = run("check-review", "--pre-push", "origin", bare.toString(), input = "")
        assertThat(empty.first).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(empty.third).contains("pre-push")
        assertThatThrownBy { run("check-review", "main") }.isInstanceOf(UsageException::class.java)
        assertThatThrownBy {
            run(
                "review-record",
                "--report",
                "r.md",
                "--base",
                head,
                "--head",
                head,
                "--kind",
                "full"
            )
        }.isInstanceOf(UsageException::class.java)
    }
}
