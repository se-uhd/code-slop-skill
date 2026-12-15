package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.tests.TestFiles

/**
 * The review areas of `rules/review.toml` that the changed files of a review need (ADR 016), following the table
 * "Kinds of review" of `adversarial-review-diff`. A test or test data needs `fixes-at-the-root-cause`, and a document
 * for people needs `documentation`. An instruction for an agent needs `safety-and-security` and `documentation`. A
 * configuration file needs four areas, and any other file, such as code, a script, or a hook, needs all seven.
 */
class ReviewAreas(
    private val testFiles: TestFiles
) {
    /** The areas that the files [paths] need, in the order of `rules/review.toml`. */
    fun of(paths: Collection<String>): List<String> {
        val needed = paths.flatMap(::of).toSet()
        return ALL.keys.filter { it in needed }
    }

    private fun of(path: String): Set<String> {
        val name = path.substringAfterLast('/')
        val directories = path.split('/').dropLast(1)
        val extension = name.substringAfterLast('.', "").lowercase()
        return when {
            testFiles.isTest(path) || directories.intersect(TEST_DIRECTORIES).isNotEmpty() -> {
                setOf(FIXES)
            }

            name in AGENT_FILES || (extension in TEXTS && directories.intersect(AGENT_DIRECTORIES).isNotEmpty()) -> {
                setOf(SAFETY, DOCUMENTATION)
            }

            CONFIGURATION_NAME.containsMatchIn(name) || directories.take(2) == WORKFLOWS -> {
                CONFIGURATION
            }

            extension in TEXTS || directories.firstOrNull() in DOCUMENTS || DOCUMENT_NAME.containsMatchIn(name) -> {
                setOf(DOCUMENTATION)
            }

            extension in CONFIGURATION_EXTENSIONS -> {
                CONFIGURATION
            }

            else -> {
                ALL.keys
            }
        }
    }

    companion object {
        /** The titles of the areas in `rules/review.toml` by key, in catalog order. */
        val ALL: Map<String, String> by lazy {
            Catalog.bundled.groups
                .filter { it.catalog == "review" }
                .associate { it.id to it.title }
        }

        /** The areas that [text] names by key or title, such as the text in the areas placeholder of a brief. */
        fun named(text: String): Set<String> =
            ALL.filter { (key, title) -> words(key, title).containsMatchIn(text) }.keys

        private fun words(vararg names: String): Regex =
            Regex("""(?<![\w-])${names.joinToString("|", "(?:", ")") { Regex.escape(it) }}(?![\w-])""", IGNORE_CASE)

        private val IGNORE_CASE = RegexOption.IGNORE_CASE
        private const val SAFETY = "safety-and-security"
        private const val DOCUMENTATION = "documentation"
        private const val FIXES = "fixes-at-the-root-cause"
        private val CONFIGURATION = setOf("functional-correctness", SAFETY, "robustness", FIXES)
        private val TEST_DIRECTORIES =
            setOf("test", "tests", "__tests__", "__mocks__", "__fixtures__", "fixtures", "testdata", "e2e")
        private val AGENT_FILES = setOf("AGENTS.md", "CLAUDE.md", "GEMINI.md", "SKILL.md", ".cursorrules")
        private val AGENT_DIRECTORIES = setOf("skills", "rules", "agents", "prompts", "commands")
        private val TEXTS = setOf("md", "markdown", "mdc", "rst", "adoc", "txt")
        private val DOCUMENTS = setOf("docs", "doc")
        private val DOCUMENT_NAME = Regex("""^(?:README|CHANGELOG|LICENSE|CONTRIBUTING|NOTICE)""")
        private val WORKFLOWS = listOf(".github", "workflows")
        private val CONFIGURATION_NAME =
            Regex("""^(?:requirements|Dockerfile|Containerfile|docker-compose|\.gitlab-ci|\.tool-versions)""")
        private val CONFIGURATION_EXTENSIONS =
            setOf("toml", "yaml", "yml", "json", "jsonc", "xml", "properties", "ini", "cfg", "conf", "lock")
    }
}
