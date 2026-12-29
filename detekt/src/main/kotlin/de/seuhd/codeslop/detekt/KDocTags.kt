package de.seuhd.codeslop.detekt

import org.jetbrains.kotlin.kdoc.parser.KDocKnownTag
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.kdoc.psi.impl.KDocLink
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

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

// ADR-006 the parser also reads the name after a tag such as @throws as a link, but without brackets
internal fun KDoc.linkedNames(): Set<String> =
    collectDescendantsOfType<KDocLink> { it.text.startsWith("[") }
        .map { it.getLinkText().removeSurrounding("`") }
        .toSet()
