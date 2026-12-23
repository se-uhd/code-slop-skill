package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.PatternDetector

/** `neverfail-test`: tests that skip themselves where Docker is missing. */
class TestcontainersDisabledWithoutDocker :
    PatternDetector(
        "neverfail-test",
        "kotlin/testcontainers",
        """disabledWithoutDocker\s*=\s*true""",
        "The tests skip themselves silently where Docker is missing, such as in CI. Let them fail instead."
    )

/**
 * `neverfail-test`: a WebTestClient assertion, or a `jsonPath` or `xpath` matcher, that selects what to check
 * but never calls the check, such as `expectStatus()`.
 */
class SpringAssertionWithoutCheck :
    PatternDetector(
        "neverfail-test",
        "kotlin/spring-boot-test",
        """\.(?:expectStatus|expectHeader|expectCookie)\s*\(\s*\)(?!\s*\.)|""" +
            """\.(?:jsonPath|xpath)\s*\([^()\n]*\)(?!\s*[.{])""",
        "The assertion never calls a check and checks nothing. Add the check, such as isOk() or isEqualTo()."
    )
