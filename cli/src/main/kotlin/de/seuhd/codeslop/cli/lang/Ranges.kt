package de.seuhd.codeslop.cli.lang

/** The number of the indices in the range from its bounds, while `count()` takes a step for each index. */
val IntRange.size: Int get() = last - first + 1
