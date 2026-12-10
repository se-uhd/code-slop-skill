package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The detectors of the comment rules `comment-is-a-pointer`, `short-pointer`, and `short-doc-comment` for every
 * language without a native tool. A doc comment must be short, and any other comment must be a short pointer to a
 * decision record, a document, or an external constraint. A pointer names a record by the value of its number, so
 * `ADR-1` names `0001-cache.md`. A pointer with an exemption comment on its first line has the lines of an external
 * constraint. A rule that `[comments] rules` leaves out is not checked.
 */
class CommentRules(
    private val root: Path,
    private val policy: CommentPolicy
) {
    private val adrDirectory =
        policy.adrDirectory ?: CommentPolicy.ADR_DIRECTORIES.firstOrNull { root.resolve(it).isDirectory() }
    private val adrFolder = adrDirectory?.let { RepositoryPaths.resolve(root, it, "[comments] adr-directory") }
    private val external = Regex("^" + Regex.escape(policy.externalPrefix) + """https?://\S+ \S""")
    private val linkAndWord = Regex("^" + Regex.escape(policy.externalPrefix) + """https?://\S+\s+\S+\s*$""")
    private val adrIds: Set<String> by lazy { adrIds() }
    private val anchors = mutableMapOf<String, Set<String>>()

    /** Returns the message of the violation of [group], or null when it has none. */
    fun check(group: CommentGroup): String? {
        val lines = group.text
        return when {
            exempt(group) || lines.isEmpty() -> null
            group.isDoc -> if ("short-doc-comment" in policy.rules) doc(group, lines) else null
            else -> pointer(lines, externalPointerStart(group) != null)
        }
    }

    /**
     * The line of the file that starts the pointer to an external constraint of [group], with the prefix, the link, and
     * the first word of the reason, or null when [group] is no such pointer.
     */
    fun externalPointerStart(group: CommentGroup): Int? {
        val first = group.lines.indices.firstOrNull { !group.directives[it] && !group.exemptions[it] }
        val pointer = !exempt(group) && !group.isDoc && "external" in policy.pointers
        return first?.takeIf { pointer && external.containsMatchIn(group.lines[it]) }?.let { group.textLines[it] }
    }

    /** Whether [text], the start of a pointer to an external constraint, holds only the link and the first word. */
    fun holdsOnlyLinkAndWord(text: String): Boolean = linkAndWord.containsMatchIn(text)

    private fun exempt(group: CommentGroup): Boolean = group.directive && policy.directiveExemptsGroup

    private fun doc(
        group: CommentGroup,
        lines: List<String>
    ): String? {
        val count = if (policy.countBlankDocLines) lines.size else lines.count { it.isNotBlank() }
        val max = if (group.kind == CommentGroup.Kind.PACKAGE_DOC) policy.maxPackageLines else policy.maxDocLines
        return if (max != null && count > max) {
            "the doc comment has $count lines, more than $max. Delete what the code or the name already says, and " +
                "move a decision into a decision record (short-doc-comment)."
        } else {
            null
        }
    }

    private fun pointer(
        lines: List<String>,
        external: Boolean
    ): String? {
        val first = lines.first()
        val broken = if (external || "comment-is-a-pointer" !in policy.rules) null else target(first)
        val exemption = EXEMPTION.containsMatchIn(first)
        val max = if (policy.onePointerLine && !external && !exemption) 1 else policy.maxPointerLines
        return when {
            broken != null -> {
                "$broken (comment-is-a-pointer)."
            }

            lines.size > max && "short-pointer" in policy.rules -> {
                "the comment has ${lines.size} lines, more than $max. Move the explanation into the record " +
                    "that it points to (short-pointer)."
            }

            else -> {
                null
            }
        }
    }

    private fun target(first: String): String? {
        val adr = (if ("adr-draft" in policy.pointers) ADR_OR_DRAFT else ADR).find(first)
        val doc = if ("doc" in policy.pointers) DOC.find(first) else null
        return when {
            adr != null && "adr" in policy.pointers -> {
                record(adr)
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

    private fun record(adr: MatchResult): String? {
        val id = key(adr.groupValues.drop(1).first { it.isNotEmpty() })
        return when {
            adrDirectory == null -> {
                "the pointer names ${adr.value}, but none of ${CommentPolicy.ADR_DIRECTORIES.joinToString()} " +
                    "exists. Set [comments] adr-directory to the folder of the decision records"
            }

            id in adrIds -> {
                null
            }

            else -> {
                "the pointer names ${adr.value}, which $adrDirectory/ does not hold"
            }
        }
    }

    private fun document(
        path: String,
        anchor: String
    ): String? {
        val file =
            try {
                RepositoryPaths.resolve(root, path, "the pointer")
            } catch (_: UnsafePathException) {
                null
            }
        return when {
            file == null || !file.isRegularFile() -> {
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
            "'ADR-<number> <text>'".takeIf { "adr" in policy.pointers },
            "'<file>.md#<anchor> <text>'".takeIf { "doc" in policy.pointers },
            "'${policy.externalPrefix}<link> <reason>'".takeIf { "external" in policy.pointers }
        ).let { if (it.size > 1) it.dropLast(1).joinToString() + " or " + it.last() else it.joinToString() }

    private fun adrIds(): Set<String> {
        val folder = adrFolder
        if (folder == null || !folder.isDirectory()) return emptySet()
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
            .mapNotNull { (ADR_FILE.find(it) ?: DRAFT_FILE.find(it))?.groupValues?.get(1)?.let(::key) }
            .toSet()
    }

    companion object {
        private val ADR = Regex("""^ADR[- ](\d+)\b""")
        private val EXEMPTION = Regex("""code-slop:\s*allow(?:-file)?\b""")
        private val ADR_OR_DRAFT = Regex("""^ADR(?:[- ](\d+)|-([a-z][a-z0-9-]*-\d{2}))\b""")
        private val ADR_FILE = Regex("""^(\d+)-.*\.md$""")
        private val DRAFT_FILE = Regex("""^([a-z][a-z0-9-]*-\d{2})-[a-z0-9-]+\.md$""")
        private val DOC = Regex("""^([\w./-]+\.md)(?:#([\w-]+))?(?:\s|$)""")
        private val FENCE = Regex("""^\s*(```|~~~)""")
        private val HEADING = Regex("""^#{1,6}\s+(.*?)\s*#*\s*$""")
        private val NOT_SLUG = Regex("""[^\p{L}\p{N}\s_-]""")

        private fun key(id: String): String = if (id.all(Char::isDigit)) id.trimStart('0').ifEmpty { "0" } else id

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
