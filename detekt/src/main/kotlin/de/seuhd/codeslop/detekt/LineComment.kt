package de.seuhd.codeslop.detekt

import com.intellij.psi.PsiComment
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import dev.detekt.api.valueOrNull
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * Reports each comment other than KDoc, unless it is a one-line reference `// ADR-NNN <text>` to an ADR in the folder
 * `adrDirectory`, by default the first of `docs/adr`, `doc/adr`, `docs/decisions`, and `doc/decisions` that exists.
 * `// External: <link> <reason>` with at most `maxLines` lines also passes, for a constraint of a library or platform.
 * Comments on consecutive lines count as one comment (`comment-is-a-reference` and `short-reference` of
 * `[comments] rules`). A suppression comment goes inside a reference, as in
 * `// ADR-024 code-slop: allow neverfail-test <reason>`, which can then have up to `maxLines` lines.
 */
class LineComment(
    config: Config
) : Rule(config, "Comments other than KDoc must be '// ADR-NNN <text>' or '// External: <link> <reason>'.") {
    private val adrDirectories = config.valueOrNull<String>("adrDirectory")?.let(::listOf) ?: ADR_DIRECTORIES
    private val maxLines: Int by config(MAX_LINES)

    override fun visitKtFile(file: KtFile) {
        super.visitKtFile(file)
        val text = file.text
        val lineOf = { comment: PsiComment -> text.substring(0, comment.textRange.startOffset).count { it == '\n' } }
        val groups = mutableListOf<MutableList<PsiComment>>()
        for (comment in file.collectDescendantsOfType<PsiComment>().filter { it !is KDoc }) {
            val last = groups.lastOrNull()?.last()
            if (last != null && last.tokenType == KtTokens.EOL_COMMENT && lineOf(comment) == lineOf(last) + 1) {
                groups.last() += comment
            } else {
                groups += mutableListOf(comment)
            }
        }
        val folder by lazy { adrFolder(Path.of(file.virtualFilePath)) }
        val adrs by lazy { folder?.let(::adrNumbers).orEmpty() }
        for (group in groups) {
            val numbers = referencedAdrs(group)
            val message =
                when {
                    numbers != null -> {
                        numbers.firstOrNull { it.toBigInteger() !in adrs }?.let { number ->
                            unknown(number, adrDirectories.filter { folder?.endsWith(it) ?: true })
                        }
                    }

                    external(group) -> {
                        null
                    }

                    else -> {
                        FORMAT
                    }
                }
            message?.let { report(Finding(Entity.from(group.first()), it)) }
        }
    }

    private fun firstText(group: List<PsiComment>): String =
        group
            .first()
            .text
            .removePrefix("//")
            .trim()

    private fun lineComments(group: List<PsiComment>): Boolean = group.all { it.tokenType == KtTokens.EOL_COMMENT }

    private fun external(group: List<PsiComment>): Boolean =
        lineComments(group) && group.size <= maxLines && EXTERNAL.matches(firstText(group))

    private fun referencedAdrs(group: List<PsiComment>): List<String>? {
        val reference = firstText(group)
        val text =
            REFERENCE
                .matchEntire(reference)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        val lines = if (SUPPRESSION.containsMatchIn(reference)) maxLines else 1
        val wellFormed = group.size <= lines && lineComments(group) && text.replace(ADR, "").any { it.isLetter() }
        return if (wellFormed) ADR.findAll(reference).map { it.groupValues[1] }.toList() else null
    }

    private fun adrFolder(source: Path): Path? =
        generateSequence(source.toAbsolutePath().parent) { it.parent }
            .flatMap { parent -> adrDirectories.map(parent::resolve) }
            .firstOrNull { it.isDirectory() }

    private fun adrNumbers(folder: Path): Set<BigInteger> =
        Files.list(folder).use { paths ->
            paths
                .toList()
                .mapNotNull {
                    ADR_FILE
                        .matchEntire(it.name)
                        ?.groupValues
                        ?.get(1)
                        ?.toBigInteger()
                }.toSet()
        }

    private companion object {
        // ADR-005 an external reference and a reference with a suppression comment have up to three lines
        const val MAX_LINES = 3
        private val ADR = Regex("""ADR-(\d+)\b""")
        private val SUPPRESSION = Regex("""code-slop:\s*allow(?:-file)?\b""")
        private val REFERENCE = Regex("""ADR-\d+ (.+)""")
        private val ADR_FILE = Regex("""(\d+)-.+\.md""")
        private val EXTERNAL = Regex("""External: https?://\S+ \S.*""")
        const val FORMAT =
            "Delete the comment. Encode a rule as a type, a test, or a check. Record a decision in an ADR, and refer " +
                "to it with '// ADR-NNN <text>'. For a constraint of a library or platform, write " +
                "'// External: <link> <reason>'."

        // ADR-006 the folders that check-comments looks for, in the same order
        private val ADR_DIRECTORIES = listOf("docs/adr", "doc/adr", "docs/decisions", "doc/decisions")

        fun unknown(
            number: String,
            directories: List<String>
        ) = "The reference names ADR-$number, which is not in ${directories.joinToString(" or ")}. " +
            "Refer to the ADR that states the reason."
    }
}
