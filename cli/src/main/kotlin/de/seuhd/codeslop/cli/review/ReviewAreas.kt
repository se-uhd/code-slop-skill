package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.tests.TestFiles

/**
 * The areas of `rules/review.toml` that the changed files of a review need (ADR 016), by the table "Kinds of review" of
 * `adversarial-review-diff`. A test or test data needs the fixes at the root cause, and a document for a person the
 * documentation. An instruction for an agent needs the safety and security and the documentation, a configuration four
 * areas, and any other file, such as the code, a script, or a hook, all seven.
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
            testFiles.isTest(path) || directories.any { it in TEST_DIRECTORIES } -> {
                setOf(FIXES)
            }

            name in AGENT_FILES || (extension in TEXTS && directories.any { it in AGENT_DIRECTORIES }) -> {
                setOf(SAFETY, DOCUMENTATION)
            }

            CONFIGURATION_NAMES.any { name.startsWith(it) } || directories.take(2) == WORKFLOWS -> {
                CONFIGURATION
            }

            extension in TEXTS || directories.firstOrNull() in DOCUMENTS ||
                DOCUMENT_NAMES.any {
                    name.startsWith(
                        it
                    )
                }
            -> {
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
        /** The areas of `rules/review.toml` by their key, with their title, in the order of the catalog. */
        val ALL: Map<String, String> by lazy {
            Catalog.bundled.groups
                .filter { it.catalog == "review" }
                .associate { it.id to it.title }
        }

        /** The areas that [text] names by their key or their title, such as the part of the areas of a brief. */
        fun named(text: String): Set<String> =
            ALL
                .filter { (key, title) -> listOf(key, title).any { word(it).containsMatchIn(text) } }
                .keys

        private fun word(name: String): Regex = Regex("""(?<![\w-])${Regex.escape(name)}(?![\w-])""", IGNORE_CASE)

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
        private val DOCUMENT_NAMES = listOf("README", "CHANGELOG", "LICENSE", "CONTRIBUTING", "NOTICE")
        private val WORKFLOWS = listOf(".github", "workflows")
        private val CONFIGURATION_NAMES =
            listOf("requirements", "Dockerfile", "Containerfile", "docker-compose", ".gitlab-ci", ".tool-versions")
        private val CONFIGURATION_EXTENSIONS =
            setOf("toml", "yaml", "yml", "json", "jsonc", "xml", "properties", "ini", "cfg", "conf", "lock")
    }
}
