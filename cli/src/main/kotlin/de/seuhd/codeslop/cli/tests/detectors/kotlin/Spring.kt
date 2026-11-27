package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.PatternDetector

/** I4b: a test that reads the console text to decide on a log line. */
class SpringOutputCapture :
    PatternDetector(
        "I4b",
        "kotlin/spring-boot-test",
        """\b(?:OutputCaptureExtension|CapturedOutput)\b|\bSystem\.set(?:Out|Err)\s*\(""",
        "The test reads the console text, which breaks when another line contains the word it looks for. Use a " +
            "ListAppender."
    )

/** N5: tests that skip themselves where Docker is missing. */
class TestcontainersDisabledWithoutDocker :
    PatternDetector(
        "N5",
        "kotlin/testcontainers",
        """disabledWithoutDocker\s*=\s*true""",
        "The tests skip themselves silently where Docker is missing, such as in CI. Let them fail instead."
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
