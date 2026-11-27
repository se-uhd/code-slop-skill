package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.PatternDetector

private const val MESSAGE =
    "Call counts and call order break on a refactoring that keeps the behavior. Assert the outcome, or allow it " +
        "when the interaction is the requirement."

/** I2: call counts and call order with Mockito. */
class MockitoInteractions :
    PatternDetector(
        "I2",
        "kotlin/mockito",
        """\b(?:inOrder\s*\(|verifyNoMoreInteractions\s*\(|verifyNoInteractions\s*\(|mockingDetails\s*\(|""" +
            """times\s*\(\s*\d+\s*\))""",
        MESSAGE
    )

/** I2: call counts and call order with MockK. */
class MockkInteractions :
    PatternDetector(
        "I2",
        "kotlin/mockk",
        """\b(?:verifyOrder\s*\{|verifySequence\s*\{|confirmVerified\s*\(|verify\s*\(\s*exactly\s*=)""",
        MESSAGE
    )
