package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.support.valuesIn
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class ConfigKeysTest {
    private fun unknown(toml: String): List<String> =
        ConfigKeys.unknown(Toml.parse(toml)).map { (it.path.map(Any::toString) + it.key).joinToString(".") }

    @Test
    fun `passes each key that the commands and the skills read`() {
        assertThat(unknown(EVERY_KEY)).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '"',
        value = [
            "[exemptions]\\nafter = []                    | exemptions",
            "[vendor]\\nrunner = 'run.sh'                 | vendor",
            "[session]\\nbriefs = true                    | session",
            "[writing]\\nkinds = []                       | writing",
            "[messages]\\nkinds = []                      | messages",
            "[tests.searches]\\ncalls = []                | tests.searches",
            "[tests]\\nconventions = 'off'                | tests.conventions",
            "[tests.go]\\nbuild-tags = []                | tests.go.build-tags",
            "[tests.rules.fixed-sleep]\\nexclude = []     | tests.rules",
            "[commit]\\nbody = 'bullets'                  | commit",
            "[markdown]\\nfiles = 'tree'                  | markdown.files",
            "[markdown]\\nlimits = 'limits.yml'           | markdown.limits",
            "[markdown]\\nmax-lines-advice = 'Cut.'       | markdown.max-lines-advice",
            "[markdown]\\nrule-folder = '.claude/rules'   | markdown.rule-folder",
            "[markdown]\\ntree-exclude = []               | markdown.tree-exclude",
            "[markdown]\\npreface-is-section = true       | markdown.preface-is-section",
            "[markdown]\\nadr-bullets = ['* ']            | markdown.adr-bullets",
            "[markdown]\\nadr-status-message = 'Pick.'    | markdown.adr-status-message",
            "[markdown.rule-index]\\nfiles = []           | markdown.rule-index",
            "[comments]\\ndraft-flag = true               | comments.draft-flag",
            "[review]\\nwitnessed = true                  | review.witnessed",
            "[review]\\nremind-commits = 10               | review.remind-commits",
            "[review]\\nremind-hours = 24                 | review.remind-hours",
            "[review]\\nverify-lines = 30                 | review.verify-lines",
            "[install]\\npi-extension = 'ext.ts'          | install.pi-extension",
            "[install]\\nlauncher = 'hook.sh'             | install.launcher",
            "[hook]\\nstop-blocks = 3                     | hook.stop-blocks",
            "[models]\\ntla = 'models/tla'                | models",
            "[vocabulary.avoid]\\nwords = []             | vocabulary",
            "[glossary]\\nexclude = []                    | glossary",
            "[catalog]\\nrepositories = []               | catalog",
            "[rules.fixed-wait]\\nenable = false          | rules.fixed-wait.enable",
            "[rules.neverfail-test]\\ntemplate = 'a.md'   | rules.neverfail-test.template",
            "[rules.keep-a-changelog]\\nmin-options = 2   | rules.keep-a-changelog.min-options",
            "[rules.fixed-wait]\\nlast-unchecked-release = '1' | rules.fixed-wait.last-unchecked-release",
            "[review]\\nexempt = [{ path = 'a', line = '#' }] | review.exempt.0.line",
            "[[tools.declined]]\\ntool = 'x'\\nwhy = 'y'      | tools.declined.0.why"
        ]
    )
    fun `names a key of an earlier release or a misspelled key at its table`(
        toml: String,
        key: String
    ) {
        assertThat(unknown(toml.replace("\\n", "\n"))).containsExactly(key)
    }

    @Test
    fun `starts each finding with the configuration file and names the table or the entry of an array`() {
        val values =
            Toml.parse(
                "[vendor]\n[review]\nwitnessed = true\n[tests]\nexclude = ['a', { path = 'b', x = 1 }]\n"
            )

        val source = "config/code-slop.toml"

        val problems = ConfigKeys.problems(values, source)
        val problem = ConfigKeys.problems(values, table = "review").single()

        assertThat(problems).hasSize(3).allSatisfy { assertThat(it).startsWith(source) }
        assertThat(problems.map { valuesIn(it, "vendor", "[review]", "witnessed", "2", "[tests]", "exclude", "x") })
            .containsExactly(
                listOf("vendor"),
                listOf("[review]", "witnessed"),
                listOf("2", "[tests]", "exclude", "x")
            )
        assertThat(problem).startsWith("[review] ")
        assertThat(valuesIn(problem, "[review]", "witnessed")).containsExactly("[review]", "witnessed")
    }

    private companion object {
        const val EVERY_KEY =
            """
            [tests]
            include = ["t/*.kt"]
            exclude = ["gen/**", { path = "old/**", reason = "kept" }]
            data = ["data/*.csv"]
            baseline = "code-slop-baseline.csv"
            heuristics = "report"
            [tests.queries]
            calls = ["withText"]
            present = ["toBeVisible"]
            reason = "the helpers find texts"
            [tests.go]
            exempt-build-tags = ["probe"]
            reason = "a person reads the log"
            [tests.bats]
            bash = "5.2"
            [tests.bats.bash-files]
            "tests/mac.bats" = "3.2"
            [rules]
            flaky-test = false
            [rules.keep-a-changelog]
            last-unchecked-release = "4.1.0"
            [rules.architecture-decision-record]
            template = "doc/adr/template.md"
            min-options = 2
            max-options = 5
            [rules.neverfail-test]
            enabled = true
            reason = "a reason"
            exclude = ["x/**"]
            min-words = 4
            prefixes = ["MAX_"]
            [suppressions]
            after = ['ADR-\d{3} ']
            [markdown]
            exclude = ["generated/**"]
            [comments]
            languages = ["kotlin"]
            exclude = []
            rules = ["short-comment-lines"]
            adr-directory = "docs/adr"
            adr-repositories = ["pi-mattermost"]
            references = ["adr"]
            reference-lines = "one"
            max-reference-lines = 3
            external-prefix = "External: "
            max-doc-lines = 6
            max-package-lines = 6
            max-line-length = 120
            count-blank-doc-lines = false
            directives = ["^noqa"]
            directive-exempts-group = false
            [review]
            required = true
            exempt = ["docs/**", { path = "mise.toml", lines = "^#" }]
            remotes = ["mirror"]
            short-lines = 100
            instructions = ["AGENTS.md"]
            [install]
            skills = ["review-tests"]
            skills-dir = [".agents/skills"]
            plugin-dir = "tools/code-slop"
            [hook]
            markdown = true
            comments = true
            tests = true
            stop = true
            stop-texts = true
            review-documents = true
            git-hooks-path = ".githooks"
            [[tools.declined]]
            tool = "ktlint"
            reason = "detekt formats"
            """.trimIndent()
    }
}
