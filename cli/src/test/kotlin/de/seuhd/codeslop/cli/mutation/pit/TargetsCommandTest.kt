package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class TargetsCommandTest {
    @TempDir
    lateinit var work: Path

    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()
    private lateinit var repository: GitRepository
    private lateinit var since: String
    private lateinit var report: String
    private lateinit var unmutated: String

    @BeforeEach
    fun commit() {
        repository = GitRepository.init(work.resolve("repo"))
        repository.write("docs/design.md", "# Design\n")
        repository.write(".gitignore", "build/\n")
        since = repository.commit("test@example.org", "first")
        val fixture = Path.of(TargetsCommandTest::class.java.getResource("/mutation/pit/mutations.xml")!!.toURI())
        report = Files.copy(fixture, work.resolve("mutations.xml")).toString()
        unmutated = Files.writeString(work.resolve("unmutated"), "a.b.Unused\n").toString()
    }

    private fun run(
        vararg args: String,
        dir: Path = repository.root
    ): Int {
        val terminal = Terminal(PrintStream(out), PrintStream(err), dir, ByteArrayInputStream(ByteArray(0)))
        return Cli(terminal).run(listOf("mutation", "--tool", "pit") + args)
    }

    private fun targets(
        vararg args: String,
        dir: Path = repository.root
    ): Int = run("--targets", "--unmutated", unmutated, *args, dir = dir)

    private fun printed(): List<String> = out.toString().lines().filter { it.isNotBlank() }

    private fun copyTestClass(): Path {
        val classes = Files.createDirectories(work.resolve("repo/cli/build/classes/kotlin/test"))
        val copy = classes.resolve(TargetsCommandTest::class.java.name.replace('.', '/') + ".class")
        Files.createDirectories(copy.parent)
        Files.copy(Path.of(TargetsCommandTest::class.java.getResource("TargetsCommandTest.class")!!.toURI()), copy)
        return classes
    }

    private fun copyClassIndex(name: String) {
        val classes = Files.createDirectories(work.resolve("repo/cli/build/classes/kotlin/main/a"))
        Files.copy(Path.of(ClassIndex::class.java.getResource("ClassIndex.class")!!.toURI()), classes.resolve(name))
    }

    @Test
    fun `prints none when the change affects no class`() {
        assertThat(targets("--since", since, "--project", "cli", report)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString().trim()).isEqualTo("none")
    }

    @Test
    fun `prints all with the reason on stderr for a change that no class explains, unless it is ignored`() {
        repository.write("docs/design.md", "# Design of the tool\n")

        assertThat(targets("--since", since, report)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(targets("--since", since, "--ignore", "docs/**,README.md", report)).isEqualTo(CheckResult.EXIT_CLEAN)

        assertThat(out.toString().lines().filter { it.isNotBlank() }).containsExactly("all", "none")
        assertThat(
            err.toString().lines().filter { it.isNotBlank() }
        ).singleElement().asString().contains("docs/design.md")
    }

    @Test
    fun `prints all without a report that can be read`() {
        Files.writeString(work.resolve("broken.xml"), "<mutations>")

        targets("--since", since, work.resolve("broken.xml").toString())
        targets("--since", since, work.resolve("missing.xml").toString())

        assertThat(printed()).containsExactly("all", "all")
    }

    @Test
    fun `prints all for an empty report, without the list of its classes, or for a commit that the base lacks`() {
        Files.writeString(work.resolve("empty.xml"), "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<mutations/>\n")
        val later = repository.commit("test@example.org", "second")

        targets("--since", since, work.resolve("empty.xml").toString())
        run("--targets", "--since", since, report)
        run("--targets", "--since", since, "--unmutated", work.resolve("missing").toString(), report)
        targets("--since", later, "--base", since, report)
        targets("--since", since, "--base", later, report)
        targets("--since", since, "--base", "--output=x", report)

        assertThat(printed()).containsExactly("all", "all", "all", "all", "none", "all")
        assertThat(err.toString().lines().filter { it.isNotBlank() }).hasSize(5)
    }

    @Test
    fun `prints all for a class of the build that the full run did not cover`() {
        copyClassIndex("Index.class")
        val listed = Files.writeString(work.resolve("listed"), "${ClassIndex::class.java.name}\n").toString()

        targets("--since", since, "--project", "cli", report)
        run("--targets", "--since", since, "--project", "cli", "--unmutated", listed, report)

        assertThat(printed()).containsExactly("all", "none")
    }

    @Test
    fun `lists the classes of the group without a mutant in the report`() {
        copyClassIndex("Index.class")

        assertThat(run("--list-unmutated", "--project", "cli", report)).isEqualTo(CheckResult.EXIT_CLEAN)
        run("--list-unmutated", "--project", "cli", "--exclude", "de.seuhd.*", report)

        assertThat(printed()).containsExactly(ClassIndex::class.java.name)
        assertThat(run("--list-unmutated", "--project", "cli", work.resolve("missing.xml").toString()))
            .isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `prints the classes of a changed main file that pass the globs of the job`() {
        copyClassIndex("A.class")
        repository.write("cli/src/main/kotlin/de/seuhd/codeslop/cli/mutation/pit/ClassIndex.kt", "class ClassIndex\n")

        targets("--since", since, "--project", "cli", "--include", "de.seuhd.*", report)
        targets("--since", since, "--project", "cli", "--exclude", "de.seuhd.*", report)

        assertThat(printed()).containsExactly(ClassIndex::class.java.name, "none")
    }

    @Test
    fun `prints the classes of a shard of the group, of the change or of every class`() {
        copyClassIndex("Index.class")
        val name = ClassIndex::class.java.name
        repository.write("docs/design.md", "# Design of the tool\n")
        val listed = Files.writeString(work.resolve("listed"), "$name\n").toString()

        run("--list-shard", "--shard", "1/2", "--project", "cli", report)
        run("--list-shard", "--shard", "2/2", "--project", "cli", work.resolve("missing.xml").toString())
        run("--list-shard", "--project", "cli", "--exclude", "de.seuhd.*", report)
        run("--targets", "--since", since, "--project", "cli", "--unmutated", listed, "--shard", "1/2", report)
        run("--targets", "--since", since, "--project", "cli", "--unmutated", listed, "--shard", "2/2", report)
        run("--targets", "--since", since, "--project", "cli", "--unmutated", listed, "--shard", "1/1", report)

        assertThat(printed()).containsExactly(name, "none", "none", name, "none", "all")
        assertThat(err.toString().lines().filter { it.isNotBlank() }).hasSize(3).allMatch { "docs/design.md" in it }
    }

    @Test
    fun `splits the classes of a shard by the costs in the report, or by their sizes without it`() {
        copyClassIndex("Index.class")
        val adapter = Path.of(PitAdapter::class.java.getResource("PitAdapter.class")!!.toURI())
        Files.copy(adapter, work.resolve("repo/cli/build/classes/kotlin/main/a/Adapter.class"))
        val index = Path.of(ClassIndex::class.java.getResource("ClassIndex.class")!!.toURI())
        val (larger, smaller) =
            listOf(ClassIndex::class.java.name to index, PitAdapter::class.java.name to adapter)
                .sortedByDescending { Files.size(it.second) }
                .map { it.first }
        val costs =
            Files.writeString(
                work.resolve("costs.xml"),
                "<mutations>" + mutation(larger, 1) + mutation(smaller, 100_000) + "</mutations>\n"
            )

        run("--list-shard", "--shard", "1/2", "--project", "cli", costs.toString())
        run("--list-shard", "--shard", "1/2", "--project", "cli", work.resolve("missing.xml").toString())
        run("--list-shard", "--project", "cli", costs.toString())

        assertThat(printed()).containsExactly(smaller, larger, listOf(larger, smaller).sorted().joinToString(","))
    }

    private fun mutation(
        mutated: String,
        testsRun: Int
    ) = "<mutation status='KILLED' numberOfTestsRun='$testsRun'><mutatedClass>$mutated</mutatedClass></mutation>"

    @Test
    fun `prints the classes of a shard among the classes of a change`() {
        copyClassIndex("Index.class")
        val adapter = Path.of(PitAdapter::class.java.getResource("PitAdapter.class")!!.toURI())
        Files.copy(adapter, work.resolve("repo/cli/build/classes/kotlin/main/a/Adapter.class"))
        val index = Path.of(ClassIndex::class.java.getResource("ClassIndex.class")!!.toURI())
        val (larger, smaller) =
            listOf(ClassIndex::class.java.name to index, PitAdapter::class.java.name to adapter)
                .sortedByDescending { Files.size(it.second) }
                .map { it.first }
        listOf("ClassIndex", "PitAdapter").forEach {
            repository.write("cli/src/main/kotlin/de/seuhd/codeslop/cli/mutation/pit/$it.kt", "class $it\n")
        }
        val options = arrayOf("--since", since, "--project", "cli", report)

        targets("--shard", "1/2", *options)
        targets("--shard", "2/2", *options)
        targets(*options)

        assertThat(printed()).containsExactly(larger, smaller, listOf(larger, smaller).sorted().joinToString(","))
    }

    @Test
    fun `refuses a shard that is not a number of a number of shards`() {
        assertThat(run("--list-shard", "--shard", "3/2", report)).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(err.toString()).contains("--shard")
    }

    @Test
    fun `chooses the classes that the readers in the record of a changed file killed, and writes those readers`() {
        copyClassIndex("Index.class")
        copyTestClass()
        val name = ClassIndex::class.java.name
        val test = TargetsCommandTest::class.java.name
        val killed =
            Files.writeString(
                work.resolve("killed.xml"),
                "<mutations><mutation detected='true' status='KILLED'><sourceFile>ClassIndex.kt</sourceFile>" +
                    "<mutatedClass>$name</mutatedClass><lineNumber>1</lineNumber><mutator>x.Math</mutator>" +
                    "<killingTest>$test.[method:reads()]</killingTest></mutation></mutations>\n"
            )
        val record = Files.writeString(work.resolve("cli.reads"), "$test\tread\tdocs/design.md\n")
        val tests = work.resolve("tests")
        repository.write("docs/design.md", "# Design of the tool\n")
        val options = arrayOf("--since", since, "--project", "cli", "--tests-file", tests.toString(), killed.toString())

        targets("--reads", record.toString(), *options)
        val chosen = Files.readString(tests)
        targets(*options)
        targets("--reads", work.resolve("missing.reads").toString(), *options)

        assertThat(printed()).containsExactly(name, "all", "all")
        assertThat(chosen).isEqualTo(test)
        assertThat(tests).isEmptyFile()
    }

    @Test
    fun `lists the test classes in a record that load a class of the group`() {
        copyClassIndex("Index.class")
        val record = Files.writeString(work.resolve("cli.reads"), "a.IndexTest\tload\t${ClassIndex::class.java.name}\n")

        assertThat(run("--list-tests", "--project", "cli", "--include", "de.seuhd.*", record.toString()))
            .isEqualTo(CheckResult.EXIT_CLEAN)
        run("--list-tests", "--project", "cli", "--exclude", "de.seuhd.*", record.toString())

        assertThat(out.toString().lines()).startsWith("a.IndexTest", "")
        assertThat(run("--list-tests", work.resolve("missing.reads").toString())).isEqualTo(CheckResult.EXIT_FAILURE)
    }

    @Test
    fun `lists the files of the checkout that the test class of each recording read`() {
        val classes = copyTestClass()
        val name = TargetsCommandTest::class.java.name
        val recordings = Files.createDirectories(work.resolve("recordings"))
        Files.writeString(recordings.resolve("notes.txt"), "no recording")
        recordReads(recordings.resolve("1.jfr")) {
            loadAnew(classes, name)
            Files.readString(repository.root.resolve("docs/design.md"))
        }

        assertThat(run("--list-reads", "--project", "cli", recordings.toString())).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(printed()).containsExactly("$name\tread\tdocs/design.md")
    }

    @Test
    fun `refuses a folder of recordings that is missing or holds a broken recording, and a root outside of Git`() {
        val broken = Files.createDirectories(work.resolve("broken"))
        Files.writeString(broken.resolve("1.jfr"), "no recording")
        val empty = Files.createDirectories(work.resolve("empty"))

        val codes =
            listOf(
                run("--list-reads", work.resolve("missing").toString()),
                run("--list-reads", broken.toString()),
                run("--list-reads", "--root", empty.toString(), empty.toString())
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(err.toString().lines().filter { it.isNotBlank() })
            .hasSize(3)
            .allMatch { it.startsWith("code-slop mutation:") }
        assertThat(run("--list-reads", empty.toString())).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString()).isEmpty()
    }

    @Test
    fun `reads a repository that --root names from outside of it`() {
        val outside = Files.createDirectories(work.resolve("outside"))

        assertThat(targets("--since", since, "--root", repository.root.toString(), report, dir = outside))
            .isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(out.toString().trim()).isEqualTo("none")
    }

    @Test
    fun `refuses another tool, a missing commit, and a directory outside of Git`() {
        val outside = Files.createDirectories(work.resolve("outside"))
        val terminal = Terminal(PrintStream(out), PrintStream(err), repository.root, ByteArrayInputStream(ByteArray(0)))

        val codes =
            listOf(
                Cli(terminal).run(listOf("mutation", "--tool", "stryker", "--targets", "--since", since, report)),
                run("--targets", report),
                run("--targets", "--since", since, report, dir = outside)
            )

        assertThat(codes).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(out.toString()).isEmpty()
        assertThat(
            err.toString().lines().filter {
                it.isNotBlank()
            }
        ).hasSize(3).allMatch { it.startsWith("code-slop mutation:") }
    }
}
