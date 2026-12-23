package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The detectors of the comment rules `comment-is-a-reference`, `short-reference`, and `short-doc-comment` for every
 * language without a tool. A doc comment must be short, and any other comment must be a short reference to an ADR, a
 * document, or an external constraint. A reference names a record by its number, so `ADR-1` names
 * `0001-cache.md`, or a record of a repository of `adr-repositories` by its name and number. A reference that opens
 * with a suppression comment may have as many lines as an external reference. The check skips a rule that
 * `[comments] rules` leaves out.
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
    private val otherRecord =
        policy.adrRepositories.takeIf { it.isNotEmpty() && "adr" in policy.references }?.let { names ->
            Regex("^(?:" + names.joinToString("|", transform = Regex::escape) + """) ADR[- ]\d+\b""")
        }
    private val anchors = mutableMapOf<String, Set<String>>()

    /** Returns the issue of [group] without a path, with its kind and the first line of [group], or null. */
    fun check(group: CommentGroup): Issue? {
        val lines = group.text
        val found =
            when {
                exempt(group) || lines.isEmpty() -> null
                group.isDoc -> if ("short-doc-comment" in policy.rules) doc(group, lines) else null
                else -> reference(lines, externalReferenceStart(group) != null)
            }
        return found?.let { (kind, message) -> Issue("", group.line, message, kind = kind) }
    }

    /**
     * The file line on which the external reference of [group] starts with the prefix, the link, and the first word
     * of the reason, or null when [group] is not an external reference.
     */
    fun externalReferenceStart(group: CommentGroup): Int? {
        val first = group.lines.indices.firstOrNull { !group.directives[it] && !group.suppressions[it] }
        val reference = !exempt(group) && !group.isDoc && "external" in policy.references
        return first?.takeIf { reference && external.containsMatchIn(group.lines[it]) }?.let { group.textLines[it] }
    }

    /** Whether [text], the first line of an external reference, holds only the link and the first word. */
    fun holdsOnlyLinkAndWord(text: String): Boolean = linkAndWord.containsMatchIn(text)

    private fun exempt(group: CommentGroup): Boolean = group.directive && policy.directiveExemptsGroup

    private fun doc(
        group: CommentGroup,
        lines: List<String>
    ): Pair<String, String>? {
        val count = if (policy.countBlankDocLines) lines.size else lines.count { it.isNotBlank() }
        val max = if (group.kind == CommentGroup.Kind.PACKAGE_DOC) policy.maxPackageLines else policy.maxDocLines
        return if (max != null && count > max) {
            LONG_DOC_COMMENT to
                "the doc comment has $count lines, more than $max. Delete what the code or the name already shows, " +
                "and move a decision into an ADR ([comments] max-doc-lines)."
        } else {
            null
        }
    }

    private fun reference(
        lines: List<String>,
        external: Boolean
    ): Pair<String, String>? {
        val first = lines.first()
        val broken = if (external || "comment-is-a-reference" !in policy.rules) null else target(first)
        val suppression = SUPPRESSION.containsMatchIn(first)
        val max = if (policy.oneReferenceLine && !external && !suppression) 1 else policy.maxReferenceLines
        return when {
            broken != null -> {
                broken.first to "${broken.second} ([comments] references)."
            }

            lines.size > max && "short-reference" in policy.rules -> {
                LONG_REFERENCE to
                    "the comment has ${lines.size} lines, more than $max. Move the explanation into the record " +
                    "that it refers to ([comments] max-reference-lines)."
            }

            else -> {
                null
            }
        }
    }

    private fun target(first: String): Pair<String, String>? {
        val adr = (if ("adr-draft" in policy.references) ADR_OR_DRAFT else ADR).find(first)
        val doc = if ("doc" in policy.references) DOC.find(first) else null
        return when {
            otherRecord?.containsMatchIn(first) == true -> {
                null
            }

            adr != null && "adr" in policy.references -> {
                record(adr)
            }

            doc != null -> {
                document(doc.groupValues[1], doc.groupValues[2])
            }

            else -> {
                NOT_A_REFERENCE to
                    "the comment is not a reference. Delete it, or encode a rule as a type, a test, or a check, " +
                    "and refer to the reason with ${forms()}"
            }
        }
    }

    private fun record(adr: MatchResult): Pair<String, String>? {
        val id = key(adr.groupValues.drop(1).first { it.isNotEmpty() })
        return when {
            adrDirectory == null -> {
                MISSING_RECORD to
                    "the reference names ${adr.value}, but none of ${CommentPolicy.ADR_DIRECTORIES.joinToString()} " +
                    "exists. Set [comments] adr-directory to the folder of the ADRs"
            }

            id in adrIds -> {
                null
            }

            else -> {
                MISSING_RECORD to "the reference names ${adr.value}, which is not in $adrDirectory/"
            }
        }
    }

    private fun document(
        path: String,
        anchor: String
    ): Pair<String, String>? {
        val file =
            try {
                RepositoryPaths.resolve(root, path, "the reference")
            } catch (_: UnsafePathException) {
                null
            }
        return when {
            file == null || !file.isRegularFile() -> {
                MISSING_DOCUMENT to "the reference names $path, which does not exist"
            }

            anchor.isNotEmpty() && anchor !in anchors.getOrPut(path) { slugs(file.readText()) } -> {
                MISSING_HEADING to "the reference names $path#$anchor, but $path has no heading with this anchor"
            }

            else -> {
                null
            }
        }
    }

    private fun forms(): String =
        listOfNotNull(
            "'ADR-<number> <text>'".takeIf { "adr" in policy.references },
            "'<repository> ADR-<number> <text>'".takeIf { otherRecord != null },
            "'<file>.md#<anchor> <text>'".takeIf { "doc" in policy.references },
            "'${policy.externalPrefix}<link> <reason>'".takeIf { "external" in policy.references }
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
        private const val LONG_DOC_COMMENT = "long-doc-comment"
        private const val LONG_REFERENCE = "long-reference"
        private const val NOT_A_REFERENCE = "comment-that-is-not-a-reference"
        private const val MISSING_RECORD = "reference-to-missing-record"
        private const val MISSING_DOCUMENT = "reference-to-missing-document"
        private const val MISSING_HEADING = "reference-to-missing-heading"
        private val ADR = Regex("""^ADR[- ](\d+)\b""")
        private val SUPPRESSION = Regex("""code-slop:\s*allow(?:-file)?\b""")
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
