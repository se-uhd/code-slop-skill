package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.vendor.JarPin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/**
 * The Git hooks that call the runner `code-slop.sh`: `.githooks/pre-push` of this repository, the vendored `pre-push`,
 * and the `commit-msg` hook of a consumer. Each test pushes to a bare remote or commits, also from a linked worktree. A
 * script in place of `java` prints its arguments and its standard input, so the tests need neither Java nor a release.
 */
class GitHookScriptsTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent
    private val data by lazy { Files.createDirectories(work.resolve("mise")) }
    private val repository by lazy { Repository(work.resolve("repo")) }
    private val remote by lazy {
        val dir = Files.createDirectories(work.resolve("remote.git")).toRealPath()
        dir.also(Repository::bare)
    }
    private val tools by lazy { tools() }

    @Test
    fun `lets a push go with a note while the commit of the remote pins a release without check-review`() {
        own(remote = BEFORE)
        java(exitCode = 2)

        val main = push(repository.root, "main")
        val topic = push(worktree("topic"), "topic")

        assertThat(listOf(main, topic)).allSatisfy { (code, output) ->
            assertThat(code).isZero()
            assertThat(output).contains("code-slop:", FIRST).doesNotContain("java ")
        }
    }

    @Test
    fun `runs check-review of the pinned release once the remote pins the first release with it`() {
        own(remote = FIRST)
        java(exitCode = 2)

        val (refused, output) = push(repository.root, "main")
        java(exitCode = 0)
        val passed = push(repository.root, "main")

        assertThat(refused).isNotZero()
        assertThat(output).contains(checkReview(), "refs/heads/main ")
        assertThat(passed.first).isZero()
    }

    @Test
    fun `stops the push with the note of the runner when Java or the jar is missing, or the jar differs`() {
        own(remote = FIRST)
        val noJava = push(repository.root, "main")
        java(exitCode = 0)
        data.resolve("installs/http-code-slop-cli").toFile().deleteRecursively()
        val missing = push(repository.root, "main")
        Files.writeString(jar(FIRST), "a jar that stayed after the pin moved")
        val stale = push(repository.root, "main")

        assertThat(listOf(noJava, missing, stale)).allSatisfy { (code, output) ->
            assertThat(code).isNotZero()
            assertThat(output).contains("code-slop:").doesNotContain("java ", "is not checked")
        }
        assertThat(noJava.second).contains("Java 17")
        assertThat(missing.second).contains(FIRST).doesNotContain(installed(FIRST).toString())
        assertThat(stale.second).contains(installed(FIRST).toString())
    }

    @Test
    fun `stops the push while the runner of this checkout differs from HEAD, and runs it once it is committed`() {
        own(remote = FIRST)
        java(exitCode = 0)
        val runner = repository.root.resolve("plugins/code-slop/hooks/code-slop.sh")
        Files.writeString(runner, Files.readString(runner) + "# a change that no commit holds\n")

        val (changed, output) = push(repository.root, "main")
        repository.commit()
        val committed = push(repository.root, "main")

        assertThat(changed).isNotZero()
        assertThat(output).contains("code-slop:", "plugins/code-slop/hooks/code-slop.sh").doesNotContain("java ")
        assertThat(committed.first).isZero()
        assertThat(committed.second).contains(checkReview())
    }

    @Test
    fun `names the remote in a note of this checkout without the user information of its URL`() {
        script(".githooks/pre-push", Files.readString(checkout.resolve(".githooks/pre-push")))
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        val url = "nope://oauth2:secret-token@example.invalid/repo.git"
        val hook = ProcessBuilder("sh", ".githooks/pre-push", "origin", url).directory(repository.root.toFile())
        hook.environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
        val started = hook.redirectErrorStream(true).start()
        started.outputStream.use { it.write("refs/heads/main $head refs/heads/main ${"0".repeat(40)}\n".toByteArray()) }
        val notes =
            started.inputStream
                .bufferedReader()
                .readLines()
                .filter { it.startsWith("code-slop:") }
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))

        assertThat(started.exitValue()).isNotZero()
        assertThat(notes)
            .singleElement()
            .asString()
            .contains("nope://example.invalid/repo.git")
            .doesNotContain("secret-token")
    }

    @Test
    fun `stops the push when the worktree pins an older release than the remote, also without a commit`() {
        own(remote = FIRST)
        java(exitCode = 0)
        repository.write("mise.toml", pin(BEFORE))

        val (code, output) = push(repository.root, "main")

        assertThat(code).isNotZero()
        assertThat(output).contains("code-slop:", FIRST, BEFORE).doesNotContain("java ")
    }

    @Test
    fun `stops a new branch with a note to fetch when the clone lacks the default branch, also without a pin`() {
        own(remote = BEFORE)
        java(exitCode = 0)
        val other = work.resolve("other")
        repository.git("clone", "-q", remote.toString(), other.toString())
        Repository(other).apply {
            write("other.txt", "a commit that the first clone lacks\n")
            commit()
            git("push", "-q", "--no-verify", "origin", "main")
        }
        val lacking = Repository(other).git("rev-parse", "HEAD")
        repository.write("mise.toml", "[tools]\njava = 'temurin-25'\n")

        val (code, output) = push(repository.root, "main:feature")

        assertThat(code).isNotZero()
        assertThat(output).contains("code-slop:", lacking).doesNotContain("java ")
    }

    @Test
    fun `runs check-review on a first push to a remote without refs only when the worktree pins a release with it`() {
        script(".githooks/pre-push", Files.readString(checkout.resolve(".githooks/pre-push")))
        script("plugins/code-slop/hooks/code-slop.sh", plugin("hooks/code-slop.sh"))
        repository.write("mise.toml", "[tools]\njava = 'temurin-25'\n")
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")
        repository.git("remote", "add", "origin", remote.toString())
        val other = Files.createDirectories(work.resolve("other.git")).toRealPath().also(Repository::bare)
        repository.git("remote", "add", "other", other.toString())
        java(exitCode = 2)

        val unpinned = push(repository.root, "main")
        repository.write("mise.toml", pin(FIRST))
        val (code, output) = git(repository.root, "push", "-q", "other", "main")

        assertThat(unpinned.first).isZero()
        assertThat(unpinned.second).contains("code-slop:", FIRST).doesNotContain("java ")
        assertThat(code).isNotZero()
        assertThat(output).contains("-jar ${installed(FIRST)} check-review --pre-push other $other")
    }

    @Test
    fun `the note of an unchecked push gives the worktree file on a first push and the remote commits otherwise`() {
        own(remote = BEFORE)
        java(exitCode = 2)
        val published = repository.git("rev-parse", "origin/main").take(12)
        val other = Files.createDirectories(work.resolve("other.git")).toRealPath().also(Repository::bare)
        repository.git("remote", "add", "other", other.toString())
        val file = "${repository.root.toRealPath()}/mise.toml"

        val first = git(repository.root, "push", "-q", "other", "main")
        val later = push(repository.root, "main")

        assertThat(listOf(first, later).map { it.first }).containsOnly(0)
        assertThat(first.second).contains("code-slop:", file, other.toString()).doesNotContain(published)
        assertThat(later.second).contains("code-slop:", published, remote.toString()).doesNotContain(file)
    }

    @Test
    fun `an own pre-push that calls the copy of vendor lets a push go once vendor keeps it as a hook that exits 0`() {
        script(".githooks/code-slop-pre-push", plugin("hooks/pre-push-stub"))
        vendored("pre-push" to $$"#!/bin/sh\n\"$(dirname \"$0\")/code-slop-pre-push\" \"$@\" || exit 1\n")
        java(exitCode = 2)

        val (code, output) = push(repository.root, "main")

        assertThat(code).isZero()
        assertThat(output).doesNotContain("java ")
    }

    @Test
    fun `an own pre-push that runs the copy of vendor through sh passes the refs on to check-review`() {
        script(".githooks/code-slop-pre-push", plugin("hooks/pre-push"))
        vendored(
            "pre-push" to $$"#!/bin/sh\nsh \"$(dirname \"$0\")/code-slop-pre-push\" \"$@\" || exit 1\n"
        )
        java(exitCode = 2)

        val (code, output) = push(repository.root, "main")

        assertThat(code).isNotZero()
        assertThat(output).contains(checkReview(), "refs/heads/main ")
    }

    @Test
    fun `checks a push from a linked worktree with the release that the worktree pins`() {
        own(remote = FIRST)
        java(exitCode = 0)

        val (code, output) = push(worktree("topic"), "topic")

        assertThat(code).isZero()
        assertThat(output).contains(checkReview(), "refs/heads/topic ")
    }

    @Test
    fun `the vendored pre-push runs the pinned jar from a linked worktree, also when CODE_SLOP_JAR names another`() {
        vendored("pre-push" to plugin("hooks/pre-push"))
        java(exitCode = 0)
        val other = Files.writeString(work.resolve("code-slop-cli-other.jar"), "other")

        val main = push(repository.root, "main", mapOf("CODE_SLOP_JAR" to other.toString()))
        val topic = push(worktree("topic"), "topic")

        assertThat(listOf(main, topic)).allSatisfy { (code, output) ->
            assertThat(code).isZero()
            assertThat(output).contains(checkReview())
        }
        assertThat(main.second).doesNotContain(other.toString())
    }

    @Test
    fun `the commit-msg of a consumer checks a commit from a linked worktree with the jar that it pins`() {
        vendored("commit-msg" to fixture(".githooks/commit-msg"))
        java(exitCode = 0)
        val topic = worktree("topic")
        Files.writeString(topic.resolve("change.txt"), "a change in the linked worktree\n")

        val (code, output) = git(topic, "commit", "-q", "-a", "-m", "docs: change a file in a linked worktree")

        assertThat(code).isZero()
        assertThat(output).contains("-jar ${installed(FIRST)} check-commit --message-file")
    }

    private fun own(remote: String) {
        script(".githooks/pre-push", Files.readString(checkout.resolve(".githooks/pre-push")))
        script("plugins/code-slop/hooks/code-slop.sh", plugin("hooks/code-slop.sh"))
        published(pin(remote))
    }

    private fun vendored(hook: Pair<String, String>) {
        script(".githooks/${hook.first}", hook.second)
        script(".claude/hooks/code-slop.sh", plugin("hooks/code-slop.sh"))
        published(pin(FIRST))
    }

    private fun published(pin: String) {
        repository.write("mise.toml", pin)
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")
        repository.git("remote", "add", "origin", remote.toString())
        repository.git("push", "-q", "--no-verify", "origin", "main")
        repository.write("change.txt", "a change that no review saw\n")
        repository.commit()
    }

    private fun script(
        path: String,
        text: String
    ) {
        val file = repository.write(path, text)
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"))
    }

    private fun plugin(path: String): String = Files.readString(checkout.resolve("plugins/code-slop/$path"))

    private fun fixture(path: String): String =
        checkNotNull(javaClass.getResource("/variants/hooks/$path.txt")).readText()

    private fun checkReview(): String = "-jar ${installed(FIRST)} check-review --pre-push origin $remote"

    private fun installed(version: String): Path =
        data.resolve("installs/http-code-slop-cli/$version/code-slop-cli-$version.jar")

    private fun jar(version: String): Path {
        Files.createDirectories(installed(version).parent)
        return Files.writeString(installed(version), "jar $version")
    }

    private fun java(exitCode: Int) {
        val java = Files.createDirectories(data.resolve("installs/java/temurin-25/bin")).resolve("java")
        Files.writeString(java, "#!/bin/sh\necho \"java $*\"\ncat\nexit $exitCode\n")
        Files.setPosixFilePermissions(java, PosixFilePermissions.fromString("rwxr-xr-x"))
    }

    private fun pin(
        version: String,
        checksum: String = JarPin.sha256(jar(version)),
        java: String = "temurin-25"
    ): String {
        val url = "https://example.org/{{ version }}/code-slop-cli-{{ version }}.jar"
        return "[tools]\njava = '$java'\n" +
            "\"http:code-slop-cli\" = { version = \"$version\", url = \"$url\", checksum = \"sha256:$checksum\" }\n"
    }

    private fun worktree(branch: String): Path {
        val dir = work.resolve(branch)
        repository.git("worktree", "add", "-q", "-b", branch, dir.toString())
        return dir.toRealPath()
    }

    private fun push(
        dir: Path,
        branch: String,
        environment: Map<String, String> = emptyMap()
    ): Pair<Int, String> = git(dir, "push", "-q", "origin", branch, environment = environment)

    private fun git(
        dir: Path,
        vararg args: String,
        environment: Map<String, String> = emptyMap()
    ): Pair<Int, String> {
        val process = ProcessBuilder(listOf(GIT, "-C", dir.toString()) + args).redirectErrorStream(true)
        process.environment().apply {
            clear()
            put("PATH", tools)
            put("HOME", work.toString())
            put("MISE_DATA_DIR", data.toString())
            put("GIT_CONFIG_GLOBAL", "/dev/null")
            put("GIT_CONFIG_NOSYSTEM", "1")
            putAll(environment)
        }
        val started = process.start()
        val output = started.inputStream.bufferedReader().readText()
        check(started.waitFor(TIMEOUT, TimeUnit.SECONDS))
        return started.exitValue() to output
    }

    private fun tools(): String {
        val dir = Files.createDirectories(work.resolve("tools"))
        Files.createSymbolicLink(dir.resolve("git"), Path.of(GIT))
        TOOLS.forEach { name ->
            listOf("/usr/bin", "/bin").map { Path.of(it, name) }.firstOrNull(Files::isExecutable)?.let {
                Files.createSymbolicLink(dir.resolve(name), it)
            }
        }
        return dir.toString()
    }

    private companion object {
        const val TIMEOUT = 60L
        const val BEFORE = "2026-12_rev3"
        const val FIRST = "2026-12_rev4"
        val TOOLS =
            listOf(
                "sh",
                "cat",
                "grep",
                "sed",
                "awk",
                "cut",
                "dirname",
                "head",
                "mktemp",
                "rm",
                "sha256sum",
                "shasum",
                "perl"
            )

        // External: https://git-scm.com/docs/git#Documentation/git.txt---exec-pathpath the directory of the Git
        // programs, which holds the git binary itself, also where the git on the PATH is a shim, such as the mise shim
        val GIT: String =
            ProcessBuilder("git", "--exec-path").start().let { process ->
                val dir =
                    process.inputStream
                        .bufferedReader()
                        .readText()
                        .trim()
                check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { "git --exec-path" }
                Path.of(dir, "git").toString()
            }
    }
}
