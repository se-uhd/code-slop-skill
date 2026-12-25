package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.size

internal fun plainCount(
    tokens: Tokens,
    range: IntRange?
): Boolean = range != null && range.size == 1 && tokens[range.first].text in setOf("0", "1")
