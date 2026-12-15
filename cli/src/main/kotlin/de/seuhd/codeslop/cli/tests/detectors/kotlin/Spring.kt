package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

/**
 * `searches-console-for-log-level`: a test that reads console output to check a log line, through a Spring Boot output
 * capture, `System.setOut`, or `System.setErr`.
 */
class SpringOutputCapture : Detector {
    override val rule = "searches-console-for-log-level"
    override val profile = "kotlin/spring-boot-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val tokens = file.tokens
        return tokens.indices
            .filter { it !in file.imports.statements && tokens[it].kind == Token.Kind.WORD }
            .filter { index ->
                val name = file.imports.resolve(tokens[index].text).substringAfterLast('.')
                name in CAPTURES ||
                    (
                        tokens.isWord(index, "setOut", "setErr") && tokens.isSymbol(index - 1, ".") &&
                            tokens.isWord(index - 2, "System")
                    )
            }.map { Finding(tokens.line(it), MESSAGE) }
            .distinct()
    }

    private companion object {
        private val CAPTURES = setOf("OutputCaptureExtension", "CapturedOutput", "OutputCaptureRule", "OutputCapture")
        const val MESSAGE =
            "The test reads the console text, so it breaks when another line contains the word that it looks for. " +
                "Use a ListAppender."
    }
}

/** `skip-without-reason`: tests that skip themselves where Docker is missing. */
class TestcontainersDisabledWithoutDocker :
    PatternDetector(
        "skip-without-reason",
        "kotlin/testcontainers",
        """disabledWithoutDocker\s*=\s*true""",
        "The tests skip themselves silently where Docker is missing, such as in CI. Let them fail instead."
    )

/**
 * `weak-assertion-of-known-value`: a Spring status matcher that accepts a whole class of statuses, such as
 * `is2xxSuccessful()` in MockMvc or WebTestClient, where the test could expect the exact status.
 */
class SpringWeakStatus :
    PatternDetector(
        "weak-assertion-of-known-value",
        "kotlin/spring-boot-test",
        """\.is[2345]xx\w*\(\s*\)""",
        "A weak assertion. Assert the exact status if it is known, such as isOk().",
        Severity.CANDIDATE
    )

/**
 * `assertion-without-check`: a WebTestClient assertion, or a `jsonPath` or `xpath` matcher, that selects what to check
 * but never calls the check, such as `expectStatus()`.
 */
class SpringAssertionWithoutCheck :
    PatternDetector(
        "assertion-without-check",
        "kotlin/spring-boot-test",
        """\.(?:expectStatus|expectHeader|expectCookie)\s*\(\s*\)(?!\s*\.)|""" +
            """\.(?:jsonPath|xpath)\s*\([^()\n]*\)(?!\s*[.{])""",
        "The assertion never calls a check, so it checks nothing. Add the check, such as isOk() or isEqualTo()."
    )
