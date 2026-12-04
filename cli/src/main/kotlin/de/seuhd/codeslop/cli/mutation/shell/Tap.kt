package de.seuhd.codeslop.cli.mutation.shell

/**
 * The output of a test command in the Test Anything Protocol (TAP), as bats prints it with `--tap`. A failing test is
 * `<file>: <name>` when the comment after it names its file, as `# (in test file <file>, line <n>)` does. Otherwise it
 * is `<name>`.
 */
class Tap(
    output: String
) {
    /** The names of the tests, without a directive such as `# skip`. */
    val tests: List<String>

    /** The failing tests. */
    val failures: List<String>

    init {
        val tests = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val failing = ArrayDeque<String>(1)
        for (line in output.lines()) {
            val result = RESULT.matchEntire(line)
            val file = FILE.matchEntire(line)
            when {
                result != null -> {
                    failing.removeFirstOrNull()?.let(failures::add)
                    val name = result.groupValues[2].replace(DIRECTIVE, "")
                    tests += name
                    if (result.groupValues[1].isNotEmpty()) failing.addLast(name)
                }

                file != null && failing.isNotEmpty() -> {
                    failures += "${file.groupValues[1]}: ${failing.removeFirst()}"
                }
            }
        }
        failing.removeFirstOrNull()?.let(failures::add)
        this.tests = tests
        this.failures = failures
    }

    private companion object {
        private val RESULT = Regex("""^(not )?ok \d+ ?(.*)$""")
        private val FILE = Regex("""^# \(in test file (.+), line \d+\)$""")
        private val DIRECTIVE = Regex("""\s+#\s*(?:skip|SKIP|todo|TODO)\b.*$""")
    }
}
