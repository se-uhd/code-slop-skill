package de.seuhd.codeslop.detekt

import org.jetbrains.kotlin.kdoc.parser.KDocKnownTag
import org.jetbrains.kotlin.kdoc.psi.api.KDoc

private val TAG = Regex("""^@(\w+)\s+\[?`?([^\s\]`]+)""")

internal fun KDoc.tagSubjects(vararg tags: KDocKnownTag): Set<String> {
    val names = tags.map { it.name.lowercase() }.toSet()
    return text
        .removePrefix("/**")
        .removeSuffix("*/")
        .lines()
        .mapNotNull { TAG.find(it.trim().removePrefix("*").trim()) }
        .filter { it.groupValues[1] in names }
        .map { it.groupValues[2] }
        .toSet()
}
