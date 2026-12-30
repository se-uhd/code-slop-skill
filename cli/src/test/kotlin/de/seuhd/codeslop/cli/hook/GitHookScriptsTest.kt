package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.util.sha256
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * The Git hooks that call the wrapper script `run-code-slop.sh`: `.githooks/pre-push` of this repository, and the
 * `pre-push` and `post-commit` hooks of a consumer. Each test pushes to a bare remote or commits, also from a
 * linked worktree. A script in place of `java` prints its arguments and its standard input, so the tests need
 * neither Java nor a release.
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
    fun `lets a push go with a note while the commit of the remote pins no release`() {
        own(remote = null)
        java(exitCode = 2)

        val main = push(repository.root, "main")
        val topic = push(worktree("topic"), "topic")

        assertThat(listOf(main, topic)).allSatisfy { [code, output] ->
            assertThat(code).isZero()
            assertThat(output).contains("code-slop:", "mise.toml").doesNotContain("java ")
        }
    }

    @Test
    fun `stops the push when the jar that the worktree pins refuses check-push, as one before 2026-12_rev7 does`() {
        own(remote = OLDER)
        java(exitCode = 2)

        val [code, output] = push(repository.root, "main")

        assertThat(code).isNotZero()
        assertThat(output).contains("-jar ${installed(OLDER)} check-push origin $remote")
    }

    @Test
    fun `runs the jar of the pinned release and lets the push pass only on exit code 0`() {
        own(remote = PINNED)
        java(exitCode = 2)

        val [refused, output] = push(repository.root, "main")
        java(exitCode = 0)
        val passed = push(repository.root, "main")

        assertThat(refused).isNotZero()
        assertThat(output).contains(ownCheck(), "refs/heads/main ")
        assertThat(passed.first).isZero()
    }

    @Test
    fun `stops the push with the note of the wrapper script when Java or the jar is missing, or the jar differs`() {
        own(remote = PINNED)
        val noJava = push(repository.root, "main")
        java(exitCode = 0)
        data.resolve("installs/http-code-slop-cli").toFile().deleteRecursively()
        val missing = push(repository.root, "main")
        Files.writeString(jar(PINNED), "a jar that stayed after the pin moved")
        val stale = push(repository.root, "main")

        assertThat(listOf(noJava, missing, stale)).allSatisfy { [code, output] ->
            assertThat(code).isNotZero()
            assertThat(output).contains("code-slop:").doesNotContain("java ", "is not checked")
        }
        assertThat(noJava.second).contains("Java 25")
        assertThat(missing.second).contains(PINNED).doesNotContain(installed(PINNED).toString())
        assertThat(stale.second).contains(installed(PINNED).toString())
    }

    @Test
    fun `stops the push while the wrapper script of this checkout differs from HEAD, and runs it after its commit`() {
        own(remote = PINNED)
        java(exitCode = 0)
        val wrapper = repository.root.resolve("plugins/code-slop/hooks/run-code-slop.sh")
        Files.writeString(wrapper, Files.readString(wrapper) + "# a change that no commit holds\n")

        val [changed, output] = push(repository.root, "main")
        repository.commit()
        val committed = push(repository.root, "main")

        assertThat(changed).isNotZero()
        assertThat(output).contains("code-slop:", "plugins/code-slop/hooks/run-code-slop.sh").doesNotContain("java ")
        assertThat(committed.first).isZero()
        assertThat(committed.second).contains(ownCheck())
    }

    @Test
    fun `names the remote in a note of this checkout without the user information of its URL`() {
        script(".githooks/pre-push", Files.readString(checkout.resolve(".githooks/pre-push")))
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        val url = "nope://oauth2:secret-token@example.invalid/repo.git"
        val hook = ProcessBuilder("sh", ".githooks/pre-push", "origin", url).directory(repository.root.toFile())
        val ended =
            hook.redirectErrorStream(true).finish(TIMEOUT, "refs/heads/main $head refs/heads/main ${"0".repeat(40)}\n")
        val notes = ended.output.lines().filter { it.startsWith("code-slop:") }

        assertThat(ended.code).isNotZero()
        assertThat(notes)
            .singleElement()
            .asString()
            .contains("nope://example.invalid/repo.git")
            .doesNotContain("secret-token")
    }

    @Test
    fun `checks the push with the release of the worktree, also an older one, and stops it without a pin`() {
        own(remote = PINNED)
        java(exitCode = 2)
        repository.write("mise.toml", pin(OLDER))

        val older = push(repository.root, "main")
        repository.write("mise.toml", "[tools]\njava = 'temurin-25'\n")
        val [code, output] = push(repository.root, "main")

        assertThat(older.first).isNotZero()
        assertThat(older.second).contains("-jar ${installed(OLDER)} check-push origin $remote")
        assertThat(code).isNotZero()
        assertThat(output).contains("code-slop:", "mise.toml").doesNotContain("java ")
    }

    @Test
    fun `checks a push when the remote and the worktree pin the release in the folder of code-slop`() {
        own(remote = null)
        repository.write(".config/code-slop/mise.toml", pin(PINNED))
        repository.commit()
        repository.git("push", "-q", "--no-verify", "origin", "main")
        repository.write("change.txt", "another change that no review saw\n")
        repository.commit()
        java(exitCode = 2)

        val [code, output] = push(repository.root, "main")

        assertThat(code).isNotZero()
        assertThat(output).contains(ownCheck())
    }

    @Test
    fun `stops a new branch with a note to fetch when the clone lacks the default branch, also without a pin`() {
        own(remote = PINNED)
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

        val [code, output] = push(repository.root, "main:feature")

        assertThat(code).isNotZero()
        assertThat(output).contains("code-slop:", lacking).doesNotContain("java ")
    }

    @Test
    fun `runs check-push on a first push to a remote without refs only when the worktree pins a release`() {
        script(".githooks/pre-push", Files.readString(checkout.resolve(".githooks/pre-push")))
        script("plugins/code-slop/hooks/run-code-slop.sh", plugin("hooks/run-code-slop.sh"))
        repository.write("mise.toml", "[tools]\njava = 'temurin-25'\n")
        repository.commit()
        repository.git("config", "core.hooksPath", ".githooks")
        repository.git("remote", "add", "origin", remote.toString())
        val other = Files.createDirectories(work.resolve("other.git")).toRealPath().also(Repository::bare)
        repository.git("remote", "add", "other", other.toString())
        java(exitCode = 2)

        val unpinned = push(repository.root, "main")
        repository.write("mise.toml", pin(PINNED))
        val [code, output] = git(repository.root, "push", "-q", "other", "main")

        assertThat(unpinned.first).isZero()
        assertThat(unpinned.second).contains("code-slop:", "mise.toml").doesNotContain("java ")
        assertThat(code).isNotZero()
        assertThat(output).contains("-jar ${installed(PINNED)} check-push other $other")
    }

    @Test
    fun `the note of an unchecked push gives the worktree file on a first push and the remote commits otherwise`() {
        own(remote = null)
        java(exitCode = 2)
        val published = repository.git("rev-parse", "origin/main").take(12)
        val other = Files.createDirectories(work.resolve("other.git")).toRealPath().also(Repository::bare)
        repository.git("remote", "add", "other", other.toString())
        val worktree = repository.root.toRealPath().toString()

        val first = git(repository.root, "push", "-q", "other", "main")
        val later = push(repository.root, "main")

        assertThat(listOf(first, later).map { it.first }).containsOnly(0)
        assertThat(first.second).contains("code-slop:", worktree, other.toString()).doesNotContain(published)
        assertThat(later.second).contains("code-slop:", published, remote.toString()).doesNotContain(worktree)
    }

    @Test
    fun `the pre-push of a consumer that runs the copy of the plugin script passes the refs on to check-push`() {
        vendored("pre-push" to PRE_PUSH)
        java(exitCode = 2)

        val [code, output] = push(repository.root, "main")

        assertThat(code).isNotZero()
        assertThat(output).contains(vendoredCheck(), "refs/heads/main ")
    }

    @Test
    fun `checks a push from a linked worktree with the release that the worktree pins`() {
        own(remote = PINNED)
        java(exitCode = 0)

        val [code, output] = push(worktree("topic"), "topic")

        assertThat(code).isZero()
        assertThat(output).contains(ownCheck(), "refs/heads/topic ")
    }

    @Test
    fun `the vendored pre-push runs the pinned jar from a linked worktree, also when CODE_SLOP_JAR names another`() {
        vendored("pre-push" to PRE_PUSH)
        java(exitCode = 0)
        val other = Files.writeString(work.resolve("code-slop-cli-other.jar"), "other")

        val main = push(repository.root, "main", mapOf("CODE_SLOP_JAR" to other.toString()))
        val topic = push(worktree("topic"), "topic")

        assertThat(listOf(main, topic)).allSatisfy { [code, output] ->
            assertThat(code).isZero()
            assertThat(output).contains(vendoredCheck())
        }
        assertThat(main.second).doesNotContain(other.toString())
    }

    @Test
    fun `the post-commit of a consumer scans a commit from a linked worktree with the jar that it pins`() {
        vendored("post-commit" to fixture(".githooks/post-commit"))
        java(exitCode = 0)
        val topic = worktree("topic")
        Files.writeString(topic.resolve("change.txt"), "a change in the linked worktree\n")

        val [code, output] = git(topic, "commit", "-q", "-a", "-m", "docs: change a file in a linked worktree")

        assertThat(code).isZero()
        assertThat(output).contains("-jar ${installed(PINNED)} scan-commit-tests HEAD")
    }

    private fun own(remote: String?) {
        script(".githooks/pre-push", Files.readString(checkout.resolve(".githooks/pre-push")))
        script("plugins/code-slop/hooks/run-code-slop.sh", plugin("hooks/run-code-slop.sh"))
        published(remote?.let { pin(it) } ?: "[tools]\njava = 'temurin-25'\n")
    }

    private fun vendored(hook: Pair<String, String>) {
        script(".githooks/${hook.first}", hook.second)
        script("$PLUGIN_DIR/hooks/run-code-slop.sh", plugin("hooks/run-code-slop.sh"))
        script("$PLUGIN_DIR/hooks/pre-push", plugin("hooks/pre-push"))
        published(pin(PINNED))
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

    // ADR-009 .githooks/pre-push runs the push check of the pinned release, by its name in that release
    private fun ownCheck(): String = "-jar ${installed(PINNED)} check-push origin $remote"

    private fun vendoredCheck(): String = "-jar ${installed(PINNED)} check-push origin $remote"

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
        checksum: String = sha256(jar(version)),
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
        val ended = process.finish(TIMEOUT)
        return ended.code to ended.output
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
        const val OLDER = "2026-12_rev3"
        const val PINNED = "2026-12_rev4"
        const val PLUGIN_DIR = ".claude/code-slop"
        const val PRE_PUSH = "#!/bin/sh\nexec sh $PLUGIN_DIR/hooks/pre-push \"$@\"\n"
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
            ProcessBuilder("git", "--exec-path").finish(TIMEOUT).let { ended ->
                check(ended.code == 0) { "git --exec-path: ${ended.error}" }
                Path.of(ended.output.trim(), "git").toString()
            }
    }
}
