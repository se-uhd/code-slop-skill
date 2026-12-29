package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Compares the configuration in the working tree with the one at a base revision (`workaround`). */
class LooseningTest {
    @TempDir
    lateinit var work: Path

    private fun config(text: String): Config = Config(Toml.parse(text))

    private fun changes(
        base: String,
        current: String
    ): List<String> = Loosening(Config.parse(work, "code-slop.toml", base), config(current)).changes()

    private fun values(
        base: String,
        current: String
    ): List<List<String>> = changes(base, current).map { valuesIn(it, VALUES) }

    @Test
    fun `finds each loosening of the files that the scan reads`() {
        val base = "[tests]\ninclude = [\"checks/*.kt\", \"tools/*.kt\"]\nexclude = [\"models/**\"]\n"
        val current =
            "[tests]\ninclude = [\"tools/*.kt\"]\n" +
                "exclude = [{ path = \"models/**\", reason = \"the models by design\" }, \"gen/**\"]\n"

        assertThat(changes(base, current)).satisfiesExactly(
            { assertThat(it).contains("gen/**", "[tests] exclude") },
            { assertThat(it).contains("checks/*.kt", "[tests] include") }
        )
    }

    @Test
    fun `finds a glob dropped from the data files, and none added`() {
        val base = "[tests]\ndata = [\"mac/*.tsv\", \"docs/*.json\"]\n"
        val current = "[tests]\ndata = [\"docs/*.json\", \"data/*.csv\"]\n"

        assertThat(changes(base, current)).singleElement().asString().contains("mac/*.tsv", "[tests] data")
        assertThat(changes(current, "$current\n")).isEmpty()
    }

    @Test
    fun `finds each loosening of a rule and none of a rule that the base turned off`() {
        val base =
            "[rules.neverfail-test]\nprefixes = [\"MAX_\", \"MIN_\", \"LIMIT_\"]\n" +
                "[rules.fragile-test]\nexclude = [\"a/**\"]\n" +
                "[rules.untested-requirement]\nenabled = false\n"
        val current =
            "[rules.neverfail-test]\nprefixes = [\"MAX_\"]\n" +
                "[rules.fragile-test]\nexclude = [\"a/**\", \"b/**\"]\nmin-words = 4\n" +
                "[rules.untested-requirement]\nexclude = [\"c/**\"]\n[rules.flaky-test]\n" +
                "enabled = false\n"

        assertThat(values(base, current))
            .containsExactly(
                listOf("flaky-test"),
                listOf("b/**", "[rules.fragile-test] exclude"),
                listOf("[rules.fragile-test] min-words", "3", "4"),
                listOf("MIN_", "[rules.neverfail-test] prefixes"),
                listOf("LIMIT_", "[rules.neverfail-test] prefixes")
            )
    }

    @Test
    fun `reads a base as it is, so that a key of an earlier release in the base switches nothing`() {
        val base =
            "[tests.rules.keep-a-changelog-format]\nenabled = false\nreason = \"the notes are on the page\"\n" +
                "[tests.rules.fixed-sleep]\nenabled = false\nreason = \"the fake server answers late\"\n"
        val current =
            "[rules.keep-a-changelog]\nenabled = false\nreason = \"the notes are on the page\"\n" +
                "[rules.flaky-test]\nenabled = false\nreason = \"the fake server answers late\"\n"

        assertThat(values(base, current))
            .containsExactly(listOf("flaky-test"), listOf("keep-a-changelog"))
    }

    @Test
    fun `reads a switch of a variation as a switch of nothing, in the base and in the working tree`() {
        val variation = "[rules.fixed-wait]\nenabled = false\nreason = \"the fake server answers late\"\n"
        val rule = "[rules.flaky-test]\nenabled = false\nreason = \"the fake server answers late\"\n"

        assertThat(changes(variation, "")).isEmpty()
        assertThat(changes("", variation)).isEmpty()
        assertThat(values(variation, rule)).containsExactly(listOf("flaky-test"))
    }

    @Test
    fun `finds a raised default of min-words, and no loosening by added prefixes of a boundary constant`() {
        val current =
            "[rules.neverfail-test]\nprefixes = [\"MIN_\", \"LIMIT_\"]\n" +
                "[rules.fragile-test]\nmin-words = 6\n"

        val other = "[rules.flaky-test]\nmin-words = 2\nprefixes = [\"A_\"]\n"

        assertThat(values("", current)).containsExactly(listOf("[rules.fragile-test] min-words", "3", "6"))
        assertThat(changes(other, "[rules.flaky-test]\nmin-words = 9\n")).isEmpty()
    }

    @Test
    fun `finds the heuristic rules reported, the form of suppression comments loosened, and the hooks turned off`() {
        val base = "[suppressions]\nafter = ['ADR-\\d{3} ']\n[hook]\nstop = true\n"
        val current = "[tests]\nheuristics = \"report\"\n[hook]\ntests = false\nstop = false\n"

        assertThat(changes(base, current)).satisfiesExactly(
            { assertThat(it).contains("[tests] heuristics", "report") },
            { assertThat(it).contains("[suppressions] after") },
            { assertThat(it).contains("[hook] tests") },
            { assertThat(it).contains("[hook] stop") }
        )
        assertThat(
            changes("[suppressions]\nafter = ['ADR-\\d{3} ']\n", "[suppressions]\nafter = ['ADR-\\d{3} ', '.*']\n")
        ).singleElement().asString().contains("'.*'", "[suppressions] after")
        assertThat(changes("", "[suppressions]\nafter = ['(ADR-\\d{3} )?', 'ADR-\\d{3} ', '[']\n")).satisfiesExactly(
            { assertThat(it).contains("'(ADR-\\d{3} )?'", "[suppressions] after") },
            { assertThat(it).contains("'['", "[suppressions] after") }
        )
        assertThat(changes("[tests]\nheuristics = \"report\"\n", "[tests]\nheuristics = \"report\"\n")).isEmpty()
    }

    @Test
    fun `finds an old Bash replaced by a new one or removed, and passes a new Bash that becomes old`() {
        val old = "[tests.bats]\nbash = \"3.2.57\"\n"

        assertThat(values(old, "[tests.bats]\nbash = \"5.2\"\n"))
            .containsExactly(listOf("[tests.bats] bash", "5.2"))
        assertThat(values(old, "")).containsExactly(listOf("[tests.bats] bash"))
        assertThat(changes(old, "[tests.bats]\nbash = \"4.0\"\n")).isEmpty()
        assertThat(changes("[tests.bats]\nbash = \"4.1\"\n", old)).isEmpty()
        assertThat(values("[tests.bats]\nbash = \"4\"\n", "")).containsExactly(listOf("[tests.bats] bash"))
    }

    @Test
    fun `finds a glob of an old Bash that is removed or set to a new one, unless the Bash of the files stays old`() {
        val old = "[tests.bats.bash-files]\n\"tests/mac-*.bats\" = \"3.2\"\n"
        val newer = "[tests.bats.bash-files]\n\"tests/mac-*.bats\" = \"5.2\"\n"

        assertThat(values(old, "")).containsExactly(listOf("[tests.bats.bash-files]", "tests/mac-*.bats"))
        assertThat(values(old, newer)).containsExactly(listOf("[tests.bats.bash-files]", "tests/mac-*.bats", "5.2"))
        assertThat(changes(old, "[tests.bats]\nbash = \"3.2\"\n")).isEmpty()
        assertThat(changes(old, "[tests.bats.bash-files]\n\"tests/mac-*.bats\" = \"4.0\"\n")).isEmpty()
        assertThat(changes(newer, "")).isEmpty()
    }

    @Test
    fun `finds each search that tests searches adds`() {
        val base = "[tests.queries]\ncalls = [\"postsOf\"]\npresent = [\"seen\"]\nreason = \"the e2e helpers\"\n"
        val current =
            "[tests.queries]\ncalls = [\"postsOf\", \"withText\"]\npresent = [\"seen\", \"toBeVisible\"]\n" +
                "reason = \"the e2e helpers\"\n"

        assertThat(values(base, current)).containsExactly(
            listOf("withText", "[tests.queries] calls"),
            listOf("toBeVisible", "[tests.queries] present")
        )
        assertThat(changes(current, base)).isEmpty()
    }

    @Test
    fun `finds each build tag that the exempt tags of Go add, and none that they drop`() {
        val base = "[tests.go]\nexempt-build-tags = [\"probe\"]\nreason = \"a person reads the log\"\n"
        val current = "[tests.go]\nexempt-build-tags = [\"probe\", \"e2e\"]\nreason = \"a person reads the log\"\n"

        assertThat(values("", base)).containsExactly(listOf("probe", "[tests.go] exempt-build-tags"))
        assertThat(values(base, current)).containsExactly(listOf("e2e", "[tests.go] exempt-build-tags"))
        assertThat(changes(current, base)).isEmpty()
    }

    @Test
    fun `finds a rule that the table rules turns off with a boolean`() {
        val base = "[rules]\nflaky-test = true\n"
        val current = "[rules]\nflaky-test = false\nneverfail-test = true\n"

        assertThat(changes(base, current)).singleElement().asString().contains("flaky-test")
        assertThat(changes(current, base)).isEmpty()
    }

    @Test
    fun `passes a configuration that checks as much or more`() {
        val base = "[tests]\nexclude = [\"models/**\"]\n[rules.flaky-test]\nexclude = [\"a/**\"]\n"
        val current =
            "[tests]\ninclude = [\"tools/*.kt\"]\n" +
                "exclude = [{ path = \"models/**\", reason = \"the models by design\" }]\n" +
                "[rules.flaky-test]\nexclude = []\n[rules.neverfail-test]\n" +
                "prefixes = [\"MAX_\", \"MIN_\", \"LIMIT_\"]\n" +
                "[suppressions]\nafter = []\n"

        assertThat(changes(base, current)).isEmpty()
    }

    @Test
    fun `reads a value of the wrong type in the base as absent, and refuses one in the working tree`() {
        val sleep = "[rules.flaky-test]\nenabled = "

        assertThat(values("$sleep\"false\"\n", "${sleep}false\n")).containsExactly(listOf("flaky-test"))
        assertThat(changes("[hook]\ntests = \"false\"\n", "[hook]\ntests = false\n"))
            .singleElement()
            .asString()
            .contains("[hook] tests")
        assertThatThrownBy { changes("", "$sleep\"no\"\n") }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageStartingWith("[rules.flaky-test] enabled ")
    }

    @Test
    fun `compares with a commit whose configuration holds a value of the wrong type`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("code-slop.toml", "[rules.flaky-test]\nenabled = \"false\"\n")
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        repository.write("code-slop.toml", "[rules.flaky-test]\nenabled = false\n")

        val issues = Loosening.issues(repository.root, head, "HEAD")

        assertThat(issues.map { it.path to it.kind }).containsExactly("code-slop.toml" to Loosening.LOOSENED)
        assertThat(issues.single().message.words()).contains("HEAD", "flaky-test")
        assertThat(issues.single().line).isNull()
    }

    @Test
    fun `compares the working tree with each configuration file of the commit, and with the defaults without one`() {
        val repository = Repository(work.resolve("repo"))
        val kept = "config/code-slop.toml"
        repository.write(
            "code-slop.toml",
            "[rules.neverfail-test]\nenabled = false\nreason = \"the old tests\"\n"
        )
        repository.write(kept, "[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        repository.git("rm", "-q", "code-slop.toml")
        val strict = Loosening.issues(repository.root, head, "HEAD")
        repository.write(kept, "[suppressions]\nafter = ['ADR-\\d{3} ']\n[hook]\ntests = false\n")

        val issues = Loosening.issues(repository.root, head, "HEAD")
        val fresh = Loosening.issues(repository.root, null, "the start")

        assertThat(strict).isEmpty()
        assertThat((issues + fresh).map { it.path to it.kind }).containsExactly(
            kept to Loosening.LOOSENED,
            kept to Loosening.LOOSENED
        )
        assertThat(issues + fresh).allSatisfy { assertThat(it.message).contains("[hook] tests = false") }
        assertThat(issues.single().message).contains("HEAD")
        assertThat(fresh.single().message).contains("the start")
    }

    @Test
    fun `names the configuration file of the commit when the working tree deletes it`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("config/code-slop.toml", "[tests]\ninclude = [\"spec/**\"]\n")
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        repository.git("rm", "-q", "config/code-slop.toml")

        val issues = Loosening.issues(repository.root, head, "HEAD")

        assertThat(issues.map { it.path to it.kind }).containsExactly("config/code-slop.toml" to Loosening.LOOSENED)
        assertThat(issues.single().message).contains("spec/**")
    }

    private companion object {
        val VALUES =
            listOf(
                "null",
                "flaky-test",
                "keep-a-changelog",
                "b/**",
                "3",
                "4",
                "5.2",
                "6",
                "[tests.bats] bash",
                "[tests.bats.bash-files]",
                "tests/mac-*.bats",
                "[rules.fragile-test] exclude",
                "[rules.fragile-test] min-words",
                "MIN_",
                "LIMIT_",
                "[rules.neverfail-test] prefixes",
                "withText",
                "toBeVisible",
                "[tests.queries] calls",
                "[tests.queries] present",
                "probe",
                "e2e",
                "[tests.go] exempt-build-tags"
            )
    }
}
