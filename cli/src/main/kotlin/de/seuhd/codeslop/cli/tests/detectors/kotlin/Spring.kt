package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Token
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.Severity

/** I4b: a test that reads the console text to decide on a log line, through any capture of Spring Boot. */
class SpringOutputCapture : Detector {
    override val rule = "I4b"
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

/** N5: tests that skip themselves where Docker is missing. */
class TestcontainersDisabledWithoutDocker :
    PatternDetector(
        "N5",
        "kotlin/testcontainers",
        """disabledWithoutDocker\s*=\s*true""",
        "The tests skip themselves silently where Docker is missing, such as in CI. Let them fail instead."
    )

/**
 * N11: a status matcher of Spring that accepts a whole class of statuses, such as `is2xxSuccessful()` of MockMvc or of
 * WebTestClient, where the test knows the exact status.
 */
class SpringWeakStatus :
    PatternDetector(
        "N11",
        "kotlin/spring-boot-test",
        """\.is[2345]xx\w*\(\s*\)""",
        "A weak assertion. Assert the exact status if it is known, such as isOk().",
        Severity.CANDIDATE
    )

/** N4: an assertion of WebTestClient that names what it checks and never calls the check, such as `expectStatus()`. */
class SpringAssertionWithoutCheck :
    PatternDetector(
        "N4",
        "kotlin/spring-boot-test",
        """\.(?:expectStatus|expectHeader|expectCookie)\s*\(\s*\)(?!\s*\.)|""" +
            """\.(?:jsonPath|xpath)\s*\([^()\n]*\)(?!\s*[.{])""",
        "The assertion has no check, so it checks nothing. Add the check, such as isOk() or isEqualTo()."
    )
