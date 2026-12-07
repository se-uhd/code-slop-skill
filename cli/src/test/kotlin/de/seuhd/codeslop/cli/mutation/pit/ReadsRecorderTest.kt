package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.checks.testing.GitRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class ReadsRecorderTest {
    @TempDir
    lateinit var work: Path

    private val root: Path get() = Files.createDirectories(work.resolve("repo"))

    private val tests =
        ClassIndex(
            listOf(
                CompiledClass("a.RulesTest", "a/RulesTest.kt", test = true),
                CompiledClass("a.BaseTest", "a/BaseTest.kt", test = true),
                CompiledClass($$"a.BaseTest$Inner", "a/BaseTest.kt", test = true),
                CompiledClass(
                    "a.DerivedTest",
                    "a/DerivedTest.kt",
                    test = true,
                    supertypes = listOf($$"a.BaseTest$Inner")
                ),
                CompiledClass("a.OuterTest", "a/OuterTest.kt"),
                CompiledClass($$"a.OuterTest$Nested", "a/OuterTest.kt", test = true),
                CompiledClass("a.Fixture", "a/Fixture.kt")
            )
        )

    private val checkout =
        setOf(
            "docs/design.md",
            "cli/src/main/resources/META-INF/services/a.Service",
            "cli/src/test/resources/fixture.txt",
            "plugins/code-slop/rules/writing.toml",
            "plugins/code-slop/rules/tests.toml",
            "docs/copy/code-slop/rules/writing.toml",
            "cli/notes.txt",
            "cli/build.gradle.kts",
            "NOTICE",
            "cli/src/main/resources/version.txt",
            "src/main/resources/root.txt"
        )

    private fun write(
        path: String,
        text: String
    ): Path {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        return Files.writeString(file, text)
    }

    private val main =
        ClassIndex(
            listOf(
                CompiledClass("a.Rules", "a/Rules.kt"),
                CompiledClass($$"a.Rules$Companion", "a/Rules.kt"),
                CompiledClass("a.Catalog", "a/Catalog.kt")
            )
        )

    private fun recorder() = ReadsRecorder(root, "cli", main, tests, checkout)

    private fun lines(vararg jvms: TestJvm): List<String> = recorder().record(jvms.toList()).lines

    @Test
    fun `names the files of the checkout that the test class of each JVM read`() {
        write("docs/design.md", "# Design\n")
        write("cli/notes.txt", "notes\n")
        val outside = Files.writeString(work.resolve("outside.txt"), "x")
        val rules =
            TestJvm(
                setOf("a.RulesTest", "a.Fixture", "java.lang.String"),
                setOf(root.resolve("docs/design.md").toString(), "notes.txt", "../docs/design.md", outside.toString())
            )

        assertThat(
            lines(rules)
        ).containsExactly("a.RulesTest\tread\tcli/notes.txt", "a.RulesTest\tread\tdocs/design.md")
    }

    @Test
    fun `names the top-level main classes that the test class of each JVM loaded`() {
        val loaded = setOf("a.RulesTest", $$"a.Rules$Companion", $$$"a.Catalog$$Lambda.0x1", "a.Fixture", "kotlin.Unit")

        assertThat(lines(TestJvm(loaded, emptySet())))
            .containsExactly("a.RulesTest\tload\ta.Catalog", "a.RulesTest\tload\ta.Rules")
    }

    @Test
    fun `takes the most derived test class and the top-level class of a nested one`() {
        write("docs/design.md", "# Design\n")
        val read = setOf(root.resolve("docs/design.md").toString())

        val derived = lines(TestJvm(setOf("a.BaseTest", $$"a.BaseTest$Inner", "a.DerivedTest"), read))
        val nested = lines(TestJvm(setOf($$"a.OuterTest$Nested"), read))
        val helper = lines(TestJvm(setOf("a.Fixture", "a.OuterTest"), read))

        assertThat(derived).containsExactly("a.DerivedTest\tread\tdocs/design.md")
        assertThat(nested).containsExactly("a.OuterTest\tread\tdocs/design.md")
        assertThat(helper).isEmpty()
    }

    @Test
    fun `gives a test class that started a process the line of a process and the files that its command names`() {
        val script = write("docs/design.md", "# Design\n")
        val built = write("cli/build/resources/test/fixture.txt", "fixture\n")
        write("cli/src/test/resources/fixture.txt", "fixture\n")
        val folder = write("cli/build/resources/main/META-INF/services/a.Service", "a.Impl\n").parent
        val commands =
            listOf(
                "/bin/bash $script build.gradle.kts",
                "git -C ${root.resolve("cli")} apply --input=$built",
                "java -cp ${root.resolve("cli/build/resources/main")}:$folder:${root.resolve("cli/notes.txt")}"
            )
        write("cli/notes.txt", "notes\n")
        write("cli/build.gradle.kts", "plugins {}\n")

        val record = lines(TestJvm(setOf("a.RulesTest"), emptySet(), commands))

        assertThat(record).containsExactly(
            "a.RulesTest\tread\t${TestReads.PROCESS}",
            "a.RulesTest\tread\tcli/notes.txt",
            "a.RulesTest\tread\tcli/src/test/resources/fixture.txt",
            "a.RulesTest\tread\tdocs/design.md"
        )
        assertThat(lines(TestJvm(setOf("a.RulesTest"), emptySet()))).isEmpty()
    }

    @Test
    fun `counts a file of the built resources as its source`() {
        write("cli/src/main/resources/META-INF/services/a.Service", "a.Impl\n")
        write("cli/src/test/resources/fixture.txt", "fixture\n")
        write("plugins/code-slop/rules/writing.toml", "[rules]\n")
        write("docs/copy/code-slop/rules/writing.toml", "[rules]\n")
        write("NOTICE", "notice\n")
        val built =
            listOf(
                write("cli/build/resources/main/META-INF/services/a.Service", "a.Impl\n"),
                write("cli/build/resources/test/fixture.txt", "fixture\n"),
                write("cli/build/resources/main/code-slop/rules/writing.toml", "[rules]\n"),
                write("cli/build/resources/main/NOTICE", "notice\n"),
                write("cli/build/classes/kotlin/main/a/Impl.class", "class")
            )

        val read = lines(TestJvm(setOf("a.RulesTest"), built.map { it.toString() }.toSet()))

        assertThat(read).containsExactly(
            "a.RulesTest\tread\tNOTICE",
            "a.RulesTest\tread\tcli/src/main/resources/META-INF/services/a.Service",
            "a.RulesTest\tread\tcli/src/test/resources/fixture.txt",
            "a.RulesTest\tread\tdocs/copy/code-slop/rules/writing.toml",
            "a.RulesTest\tread\tplugins/code-slop/rules/writing.toml"
        )
    }

    @Test
    fun `counts a built resource as its source by its path, also when the build changed the content`() {
        write("cli/src/main/resources/version.txt", "\${version}\n")
        write("src/main/resources/root.txt", "\${root}\n")
        val built =
            listOf(
                write("cli/build/resources/main/version.txt", "2026-12\n"),
                write("build/resources/main/root.txt", "root\n")
            )

        val read = lines(TestJvm(setOf("a.RulesTest"), built.map { it.toString() }.toSet()))

        assertThat(read).containsExactly(
            "a.RulesTest\tread\tcli/src/main/resources/version.txt",
            "a.RulesTest\tread\tsrc/main/resources/root.txt"
        )
    }

    @Test
    fun `leaves out a built resource without a source of the same content`() {
        write("plugins/code-slop/rules/writing.toml", "[rules]\n")
        val built = write("cli/build/resources/main/code-slop/rules/writing.toml", "[rules.changed]\n")
        val missing = write("cli/build/resources/main/code-slop/rules/tests.toml", "[rules]\n")

        val read = lines(TestJvm(setOf("a.RulesTest"), setOf(built.toString(), missing.toString())))

        assertThat(read).isEmpty()
    }

    @Test
    fun `reads the loaded classes, the read files, and a started process of a recording`() {
        val file = Files.writeString(work.resolve("read.txt"), "read")
        val testClasses =
            Path.of(
                ReadsRecorderTest::class.java.protectionDomain.codeSource.location
                    .toURI()
            )
        val recording =
            recordReads(work.resolve("test.jfr")) {
                loadAnew(testClasses, ReadsRecorderTest::class.java.name)
                Files.readString(file)
                val process = ProcessBuilder("true").start()
                check(process.waitFor(PROCESS_SECONDS, TimeUnit.SECONDS)) { "true did not end" }
            }

        val jvm = ReadsRecorder.read(recording)

        assertThat(jvm.loaded).contains(ReadsRecorderTest::class.java.name)
        assertThat(jvm.read).contains(file.toString())
        assertThat(jvm.started).containsExactly("true")
    }

    @Test
    fun `lists the files of a worktree that Git tracks or would add, and none outside of Git`() {
        val repository = GitRepository.init(work.resolve("git"))
        repository.write(".gitignore", "build/\n")
        repository.write("docs/design.md", "# Design\n")
        repository.commit("test@example.org", "first")
        Files.writeString(repository.root.resolve("new.txt"), "new\n")
        Files.writeString(Files.createDirectories(repository.root.resolve("build")).resolve("out.txt"), "out\n")

        assertThat(ReadsRecorder.checkout(repository.root))
            .containsExactlyInAnyOrder(".gitignore", "docs/design.md", "new.txt")
        assertThat(ReadsRecorder.checkout(work.resolve("missing"))).isNull()
    }

    private companion object {
        const val PROCESS_SECONDS = 30L
    }
}
