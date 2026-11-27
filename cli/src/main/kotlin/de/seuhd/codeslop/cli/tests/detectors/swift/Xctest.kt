package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.tests.PatternDetector

private const val PROFILE = "swift/xctest"

class XctestSkipWithoutReason :
    PatternDetector("N5", PROFILE, """\bXCTSkip\(\s*\)""", "A skip without a reason. Pass the reason.")

class XctestSleep :
    PatternDetector(
        "I5",
        PROFILE,
        """(?<![\w.])(?:sleep|usleep)\s*\(|\bThread\.sleep\b|\bTask\.sleep\b""",
        "A fixed sleep makes the test slow and flaky. Wait for an expectation instead.",
        inPollingLoops = false
    )

class XctestTrivialAssertion :
    PatternDetector(
        "T3",
        PROFILE,
        """\bXCTAssert(?:True)?\s*\(\s*true\s*\)|\bXCTAssertFalse\s*\(\s*false\s*\)|""" +
            """\bXCTAssert(?:Equal|Identical)\s*\(\s*([\w.]+)\s*,\s*\1\s*\)""",
        "The assertion cannot fail. Compare the result of the code under test with an independent value."
    )
