package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Tokens

internal fun plainCount(
    tokens: Tokens,
    range: IntRange?
): Boolean = range != null && range.count() == 1 && tokens[range.first].text in setOf("0", "1")
