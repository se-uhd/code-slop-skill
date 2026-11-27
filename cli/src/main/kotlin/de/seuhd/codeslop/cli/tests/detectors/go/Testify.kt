package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.PatternDetector
import de.seuhd.codeslop.cli.tests.Severity

/** N9: any error passes. */
class TestifyAnyError :
    PatternDetector(
        "N9",
        "go/testify",
        """\b(?:require|assert)\.Error\(\s*t\s*,\s*\w+\s*\)""",
        "The test passes for any error. Check it with errors.Is or errors.As.",
        Severity.CANDIDATE
    )

/** I1c: a sentinel error compared by its text. */
class TestifySentinelText :
    PatternDetector(
        "I1c",
        "go/testify",
        """\b(?:require|assert)\.EqualError\(\s*t\s*,\s*\w+\s*,\s*[\w.]+\.Error\(\)""",
        "The test compares a sentinel error by its text. Use require.ErrorIs."
    )

/** I2: call counts of a testify mock. */
class TestifyCallCounts :
    PatternDetector(
        "I2",
        "go/testify",
        """\.AssertNumberOfCalls\(""",
        "Call counts break on a refactoring that keeps the behavior. Assert the outcome."
    )
