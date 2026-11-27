package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The detectors of the comment rules CM1 to CM3 for every language without a native tool. A doc comment is short, and
 * any other comment is a short pointer to a decision record, a document, or an external constraint. A rule that
 * `[comments] rules` leaves out is not checked.
 */
class CommentRules(
    private val root: Path,
    private val policy: CommentPolicy
) {
    private val adrFolder = RepositoryPaths.resolve(root, policy.adrDirectory, "[comments] adr-directory")
    private val adrIds: Set<String> by lazy { adrIds() }
    private val anchors = mutableMapOf<String, Set<String>>()

    /** Returns the line and the message of each violation of [group]. */
    fun check(group: CommentGroup): String? {
        val lines = group.text
        return when {
            (group.directive && policy.directiveExemptsGroup) || lines.isEmpty() -> null
            group.isDoc -> if ("CM3" in policy.rules) doc(group, lines) else null
            else -> pointer(lines)
        }
    }

    private fun doc(
        group: CommentGroup,
        lines: List<String>
    ): String? {
        val count = if (policy.countBlankDocLines) lines.size else lines.count { it.isNotBlank() }
        val max = if (group.kind == CommentGroup.Kind.PACKAGE_DOC) policy.maxPackageLines else policy.maxDocLines
        return if (count > max) {
            "the doc comment has $count lines, more than $max. Delete what the code or the name already says, and " +
                "move a decision into an ADR (CM3)."
        } else {
            null
        }
    }

    private fun pointer(lines: List<String>): String? {
        val first = lines.firstOrNull().orEmpty()
        val external = "external" in policy.pointers && EXTERNAL.containsMatchIn(first)
        val broken = if (external || "CM1" !in policy.rules) null else target(first)
        val max = if (policy.onePointerLine && !external) 1 else policy.maxPointerLines
        return when {
            broken != null -> {
                "$broken (CM1)."
            }

            lines.size > max && "CM2" in policy.rules -> {
                "the comment has ${lines.size} lines, more than $max. Move the explanation into the record " +
                    "that it points to (CM2)."
            }

            else -> {
                null
            }
        }
    }

    /** Returns why [first] is not a pointer to an existing target, or null when it is one. */
    private fun target(first: String): String? {
        val adr = (if ("adr-draft" in policy.pointers) ADR_OR_DRAFT else ADR).find(first)
        val doc = if ("doc" in policy.pointers) DOC.find(first) else null
        return when {
            adr != null && "adr" in policy.pointers -> {
                val id = adr.groupValues[1]
                if (id in adrIds) null else "the pointer names ADR-$id, which ${policy.adrDirectory}/ does not hold"
            }

            doc != null -> {
                document(doc.groupValues[1], doc.groupValues[2])
            }

            else -> {
                "the comment is not a pointer. Delete it, or encode a rule as a type, a test, or a check, and point " +
                    "to the reason with ${forms()}"
            }
        }
    }

    private fun document(
        path: String,
        anchor: String
    ): String? {
        val file = root.resolve(path)
        return when {
            !file.isRegularFile() -> {
                "the pointer names $path, which does not exist"
            }

            anchor.isNotEmpty() && anchor !in anchors.getOrPut(path) { slugs(file.readText()) } -> {
                "the pointer names $path#$anchor, but $path has no heading with this anchor"
            }

            else -> {
                null
            }
        }
    }

    private fun forms(): String =
        listOfNotNull(
            "'ADR-NNN <text>'".takeIf { "adr" in policy.pointers },
            "'docs/<file>.md#<anchor>'".takeIf { "doc" in policy.pointers },
            "'External: <link> <reason>'".takeIf { "external" in policy.pointers }
        ).let { if (it.size > 1) it.dropLast(1).joinToString() + " or " + it.last() else it.joinToString() }

    private fun adrIds(): Set<String> {
        val folder = adrFolder
        if (!folder.isDirectory()) return emptySet()
        val drafts = folder.resolve("drafts")
        val names =
            Files.list(folder).use { it.map { path -> path.name }.toList() } +
                if (drafts.isDirectory()) {
                    Files.list(drafts).use {
                        it
                            .map { path ->
                                path.name
                            }.toList()
                    }
                } else {
                    emptyList()
                }
        return names
            .mapNotNull {
                ADR_FILE
                    .find(
                        it
                    )?.groupValues
                    ?.get(1) ?: DRAFT_FILE.find(it)?.groupValues?.get(1)
            }.toSet()
    }

    companion object {
        private val ADR = Regex("""^ADR-(\d{3})\b""")
        private val ADR_OR_DRAFT = Regex("""^ADR-(\d{3}|[a-z][a-z0-9-]*-\d{2})\b""")
        private val ADR_FILE = Regex("""^(\d{3})-.*\.md$""")
        private val DRAFT_FILE = Regex("""^([a-z][a-z0-9-]*-\d{2})-[a-z0-9-]+\.md$""")
        private val DOC =
            Regex("""^((?:docs/[\w./-]+|models/[\w./-]+|README|GLOSSARY|AGENTS|CHANGELOG)\.md)(?:#([\w-]+))?(?:\s|$)""")
        private val EXTERNAL = Regex("""^External: https?://\S+ \S""")
        private val FENCE = Regex("""^\s*(```|~~~)""")
        private val HEADING = Regex("""^#{1,6}\s+(.*?)\s*#*\s*$""")
        private val NOT_SLUG = Regex("""[^\p{L}\p{N}\s_-]""")

        /** The anchors of the headings of a Markdown file, as GitHub derives them. */
        fun slugs(markdown: String): Set<String> {
            var fence = false
            val seen = mutableMapOf<String, Int>()
            return markdown
                .split('\n')
                .mapNotNull { line ->
                    if (FENCE.containsMatchIn(line)) fence = !fence
                    val heading = if (fence) null else HEADING.matchEntire(line)
                    heading?.let {
                        val base =
                            it.groupValues[1]
                                .lowercase()
                                .replace(NOT_SLUG, "")
                                .trim()
                                .replace(Regex("\\s"), "-")
                        val count = seen.getOrDefault(base, 0)
                        seen[base] = count + 1
                        if (count == 0) base else "$base-$count"
                    }
                }.toSet()
        }
    }
}
