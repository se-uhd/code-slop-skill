package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.Glob

/**
 * The rule categories of the reviewers that the changed files of a review need (ADR 019), with [TESTS] for the reviewer
 * of the tests, which holds the test rule set (ADR 019), and with root cause, which every reviewer holds (ADR 026).
 * A test needs the reviewers of functional correctness and robustness and of the tests, and test data also that of
 * maintainability, architecture, and documentation, which a document needs alone. An [instructions] file or a
 * configuration needs all but the reviewer of the tests, and code needs all four. A `Dockerfile` with an extension, or
 * a pip file with `.txt`, can be a document or code too, so it needs both.
 */
class RuleCategories(
    private val testFiles: TestFiles,
    private val instructions: List<Glob> = ReviewConfig.DEFAULT_INSTRUCTIONS
) {
    /** The rule categories that the files [paths] need, in the order of [ALL]. */
    fun of(paths: Collection<String>): List<String> {
        val needed = paths.flatMap(::of).toSet()
        return ALL.filter { it in needed }
    }

    /**
     * Whether [path] needs the reviewers of a test: a test file of [TestFiles], a file below a test directory, or code
     * below `spec` or `specs`, where a document or a configuration keeps its reviewers ([TestFiles.inTestDirectory]).
     */
    fun isTest(path: String): Boolean = reviewers(path).let { it == TEST || it == TEST_DATA }

    private fun of(path: String): Set<String> = reviewers(path) + ROOT_CAUSE

    private fun reviewers(path: String): Set<String> {
        val name = path.substringAfterLast('/')
        val directories = path.split('/').dropLast(1)
        val extension = name.substringAfterLast('.', "").lowercase()
        return when {
            testFiles.isTest(path) -> {
                TEST
            }

            TestFiles.inTestDataDirectory(path) -> {
                TEST_DATA
            }

            instructions.any { it.matches(path) } -> {
                CONFIGURATION
            }

            CONFIGURATION_NAME.containsMatchIn(name) || directories.take(2) == WORKFLOWS -> {
                CONFIGURATION
            }

            REQUIREMENTS in directories && extension == PIP_SOURCE -> {
                CONFIGURATION
            }

            CONTAINER_NAME.matches(name) || requirements(name, directories, extension) -> {
                CONFIGURATION + byKind(path, name, directories, extension)
            }

            else -> {
                byKind(path, name, directories, extension)
            }
        }
    }

    private fun requirements(
        name: String,
        directories: List<String>,
        extension: String
    ): Boolean = extension == TEXT && (REQUIREMENTS_NAME.containsMatchIn(name) || REQUIREMENTS in directories)

    private fun byKind(
        path: String,
        name: String,
        directories: List<String>,
        extension: String
    ): Set<String> =
        when {
            extension in TEXTS || (extension.isEmpty() && DOCUMENT_NAME.containsMatchIn(name)) -> DOCUMENT
            extension in CONFIGURATION_EXTENSIONS -> CONFIGURATION
            directories.firstOrNull() in DOCUMENTS -> DOCUMENT
            TestFiles.inTestDirectory(path) -> TEST
            else -> ALL.toSet()
        }

    companion object {
        /** The name of the test rule set, which stands for its rules in the list of rule categories. */
        const val TESTS = "tests"

        /** The IDs of the rule categories of `rules/review.toml` in the order of the rule set, then [TESTS]. */
        val ALL: List<String> by lazy {
            Catalog.bundled.categories
                .filter { it.catalog == "review" }
                .map { it.id } + TESTS
        }

        // ADR-026 every reviewer checks the root cause of the defects of its own rule categories
        private const val ROOT_CAUSE = "root-cause"
        private val CORRECTNESS_AND_ROBUSTNESS = setOf("functional-correctness", "robustness")
        private val DOCUMENT = setOf("maintainability", "architecture", "documentation")

        // ADR-019 the reviewer of documents alone found major and critical defects in instructions and configurations
        private val CONFIGURATION =
            buildSet {
                addAll(CORRECTNESS_AND_ROBUSTNESS)
                add("security")
                addAll(DOCUMENT)
            }
        private val TEST = CORRECTNESS_AND_ROBUSTNESS + TESTS

        // ADR-019 the reviewer of documents reads test data for indirect prompt injection
        private val TEST_DATA = TEST + DOCUMENT
        private val TEXTS = setOf("md", "markdown", "mdc", "rst", "adoc", "txt")
        private val DOCUMENTS = setOf("docs", "doc")
        private val DOCUMENT_NAME = Regex("""^(?:README|CHANGELOG|LICENSE|CONTRIBUTING|NOTICE)""")
        private val WORKFLOWS = listOf(".github", "workflows")
        private val CONFIGURATION_NAME =
            Regex(
                """^(?:Dockerfile|Containerfile|\.tool-versions|CMakeLists\.txt|Gemfile|Pipfile|go\.mod|go\.sum|""" +
                    """\.npmrc|\.yarnrc)$|(?:^|[-_.])requirements(?:[-_.][\w-]+)*\.in$"""
            )
        private val REQUIREMENTS_NAME = Regex("""(?:^|[-_.])requirements[-_.]""")
        private val CONTAINER_NAME = Regex("""(?:Dockerfile|Containerfile)\..+""")
        private const val REQUIREMENTS = "requirements"
        private const val PIP_SOURCE = "in"
        private const val TEXT = "txt"
        private val CONFIGURATION_EXTENSIONS =
            setOf(
                "toml",
                "yaml",
                "yml",
                "json",
                "jsonc",
                "xml",
                "properties",
                "ini",
                "cfg",
                "conf",
                "lock",
                "lockb",
                "dockerfile",
                "containerfile"
            )
    }
}
