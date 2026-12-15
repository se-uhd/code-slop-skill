package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class FollowsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }
    private val test = "src/port.test.ts"

    private fun rules() = Scanner(repository.root, Config.EMPTY).scan(listOf(test)).errors.map { it.rule }

    private fun updateFollows(): String {
        val out = ByteArrayOutputStream()
        val quiet = PrintStream(ByteArrayOutputStream())
        ScanTestsCommand(repository.root, Config.EMPTY, PrintStream(out), quiet)
            .run(Options.parse(listOf("--update-follows")))
        return out.toString()
    }

    @Test
    fun `asks for the hash, records it, and fails when the followed function changes`() {
        repository.write("Sources/main.swift", "func apply(_ update: Int) -> Int {\n    return update + 1\n}\n")
        repository.write(
            test,
            "// code-slop: follows Sources/main.swift#apply\nexport const apply = (u: number) => u + 1\n"
        )

        val missing = rules()
        updateFollows()
        val recorded = rules()
        repository.write("Sources/main.swift", "func apply(_ update: Int) -> Int {\n    return update + 2\n}\n")
        val changed = rules()

        assertThat(missing).containsExactly("tests-copied-production-function")
        assertThat(Files.readString(repository.root.resolve(test))).containsPattern("sha256:[0-9a-f]{12}")
        assertThat(recorded).isEmpty()
        assertThat(changed).containsExactly("tests-copied-production-function")
    }

    @Test
    fun `replaces a test file through a new file, so that a failed write leaves the old text`(
        @TempDir outside: Path
    ) {
        repository.write("src/main/kotlin/Cart.kt", "fun total(): Int {\n    return 1\n}\n")
        val file = repository.write(test, "// code-slop: follows src/main/kotlin/Cart.kt#total\nval a = 1\n")
        val old = Files.createLink(outside.resolve("port.test.ts"), file)

        updateFollows()

        assertThat(Files.readString(file)).contains("sha256:")
        assertThat(Files.readString(old)).doesNotContain("sha256:")
    }

    @Test
    fun `fails on a hash that is a prefix of the recorded one, and on a path out of the repository`() {
        val outside = work.resolve("../outside-${work.fileName}.kt").normalize()
        Files.writeString(outside, "fun secret(): Int {\n    return 42\n}\n")
        repository.write("Sources/main.swift", "func apply(_ update: Int) -> Int {\n    return update + 1\n}\n")
        repository.write(test, "// code-slop: follows Sources/main.swift#apply\nexport const apply = 1\n")
        updateFollows()
        val recorded = Files.readString(repository.root.resolve(test))
        val hash = Regex("sha256:([0-9a-f]{12})").find(recorded)!!.groupValues[1]
        repository.write(
            test,
            recorded.replace(hash, hash.take(1)) + "// code-slop: follows ../${outside.fileName}#secret\n"
        )

        val findings = Scanner(repository.root, Config.EMPTY).scan(listOf(test)).errors
        updateFollows()

        assertThat(findings.map { it.rule to it.line }).containsExactly(
            "tests-copied-production-function" to 1,
            "tests-copied-production-function" to 3
        )
        assertThat(findings.first().message).contains("apply", "--update-follows")
        assertThat(findings.last().message).contains("../${outside.fileName}")
        assertThat(Files.readString(repository.root.resolve(test)))
            .contains("sha256:$hash")
            .contains("#secret\n")
            .doesNotContain("#secret sha256")
        Files.delete(outside)
    }

    @Test
    fun `fails when the followed function does not exist`() {
        repository.write("Sources/main.swift", "func other() {\n}\n")
        repository.write(test, "// code-slop: follows Sources/main.swift#\"apply(_ update:\" sha256:000000000000\n")

        assertThat(rules()).containsExactly("tests-copied-production-function")
    }

    @Test
    fun `records the hash of each reference in a file and keeps a quoted name`() {
        val cart = "src/test/kotlin/CartTest.kt"
        repository.write("src/main/kotlin/Cart.kt", "fun total(): Int {\n    return 1\n}\n")
        repository.write("Sources/main.swift", "func apply(_ update: Int) -> Int {\n    return update + 1\n}\n")
        repository.write("src/test/kotlin/OtherTest.kt", "val b = 2\n")
        repository.write(
            cart,
            "// code-slop: follows src/main/kotlin/Cart.kt#total\n" +
                "// code-slop: follows Sources/main.swift#\"apply(_ update:\"\n" +
                "// code-slop: follows src/main/kotlin/Cart.kt#missing\nval a = 1\n"
        )

        val printed = updateFollows()

        assertThat(Files.readString(repository.root.resolve(cart))).isEqualTo(
            "// code-slop: follows src/main/kotlin/Cart.kt#total sha256:07b2f56d916f\n" +
                "// code-slop: follows Sources/main.swift#\"apply(_ update:\" sha256:07db0f5a6d35\n" +
                "// code-slop: follows src/main/kotlin/Cart.kt#missing\nval a = 1\n"
        )
        assertThat(Regex("-?\\d+").find(printed)?.value).isEqualTo("1")
    }

    @Test
    fun `refuses a followed file outside the root and does not record a hash of it`(
        @TempDir outside: Path
    ) {
        Files.writeString(outside.resolve("Private.kt"), "fun token(): String {\n    return \"secret\"\n}\n")
        val text = "// code-slop: follows ${outside.resolve("Private.kt")}#token\nval a = 1\n"
        repository.write(test, text)

        val messages = Scanner(repository.root, Config.EMPTY).scan(listOf(test)).errors.map { it.message }
        updateFollows()

        assertThat(messages).singleElement().asString().startsWith("code-slop: follows")
        assertThat(repository.root.resolve(test)).hasContent(text.trimEnd())
    }
}
