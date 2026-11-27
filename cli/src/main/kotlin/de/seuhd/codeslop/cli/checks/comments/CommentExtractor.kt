package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/** Finds the comment groups of a source file with the lexer of its language and the conventions of its profile. */
class CommentExtractor(
    private val syntax: CommentSyntax
) {
    fun groups(file: SourceFile): List<CommentGroup> {
        val bodies = bodies(file)
        val single =
            file.comments.map { span ->
                val raw = file.text.substring(span.range)
                val line = file.lineOf(span.start)
                val column = span.start - file.startOf(line)
                val lines = text(raw, file)
                val directive =
                    SCANNER_DIRECTIVE.containsMatchIn(raw) || syntax.directives.any { it.containsMatchIn(raw) }
                CommentGroup(
                    line = line,
                    endLine = file.lineOf(maxOf(span.start, span.end - 1)),
                    kind = kind(raw, file),
                    lines = lines,
                    raw = raw,
                    trailing = file.codeLines[line - 1].take(column).isNotBlank(),
                    directives = lines.map { directive }
                )
            }
        return merge(single).map { lead(it, file, bodies) }
    }

    private fun kind(
        raw: String,
        file: SourceFile
    ): CommentGroup.Kind {
        val block = (file.language.syntax as? Syntax.CLike)?.blockComment
        return when {
            syntax.docMarkers.any {
                raw.startsWith(
                    it
                )
            } && raw != "/**/" && !raw.startsWith("--[[") -> CommentGroup.Kind.DOC

            block != null && raw.startsWith(block.first) -> CommentGroup.Kind.BLOCK

            else -> CommentGroup.Kind.LINE
        }
    }

    private fun text(
        raw: String,
        file: SourceFile
    ): List<String> {
        val clike = file.language.syntax as? Syntax.CLike
        val block = clike?.blockComment
        if (block != null && raw.startsWith(block.first)) {
            val inner = raw.removePrefix(block.first).removeSuffix(block.second).removePrefix("*")
            return inner
                .split('\n')
                .map {
                    it.trim().removePrefix("*").trim()
                }.dropWhile { it.isEmpty() }
                .dropLastWhile { it.isEmpty() }
        }
        val marker =
            (syntax.docMarkers + clike?.lineComments.orEmpty() + listOf("#"))
                .filter { raw.startsWith(it) }
                .maxByOrNull { it.length }
                .orEmpty()
        val rest = raw.removePrefix(marker)
        return listOf(if (rest.firstOrNull()?.isWhitespace() == true) rest.drop(1) else rest)
    }

    /** Merges consecutive line comments of the same kind that do not follow code. */
    private fun merge(comments: List<CommentGroup>): List<CommentGroup> =
        comments.fold(mutableListOf()) { groups, comment ->
            val last = groups.lastOrNull()
            if (last != null && joins(last, comment)) {
                groups[groups.lastIndex] =
                    last.copy(
                        endLine = comment.endLine,
                        lines = last.lines + comment.lines,
                        directives = last.directives + comment.directives
                    )
            } else {
                groups += comment
            }
            groups
        }

    private fun joins(
        last: CommentGroup,
        comment: CommentGroup
    ): Boolean =
        !last.trailing && !comment.trailing && last.kind == comment.kind && comment.kind != CommentGroup.Kind.BLOCK &&
            comment.line == last.endLine + 1

    /** Marks a lead comment as a doc comment by the declaration below it, as a profile without a doc marker needs. */
    private fun lead(
        group: CommentGroup,
        file: SourceFile,
        bodies: List<IntRange>
    ): CommentGroup {
        val next = file.lines.getOrNull(group.endLine).orEmpty()
        val kind =
            when {
                group.kind != CommentGroup.Kind.LINE || bodies.any { group.line in it } -> {
                    group.kind
                }

                group.trailing -> {
                    if (documents(file.lines[group.line - 1])) CommentGroup.Kind.DOC else group.kind
                }

                syntax.packageLead?.containsMatchIn(next) == true -> {
                    CommentGroup.Kind.PACKAGE_DOC
                }

                syntax.docLead?.containsMatchIn(next) == true -> {
                    CommentGroup.Kind.DOC
                }

                syntax.docHeader && file.lines.take(group.line - 1).all { it.isBlank() || it.startsWith("#!") } -> {
                    CommentGroup.Kind.DOC
                }

                else -> {
                    group.kind
                }
            }
        return group.copy(kind = kind)
    }

    /** Whether a comment after [code] documents it, such as a comment after a field. */
    private fun documents(code: String): Boolean =
        syntax.trailingDoc && syntax.trailingDocExcept?.containsMatchIn(code) != true

    /** The lines of the function bodies, from the line after the opening brace to the closing brace. */
    private fun bodies(file: SourceFile): List<IntRange> {
        val pattern = syntax.bodies ?: return emptyList()
        return pattern
            .findAll(file.code)
            .mapNotNull { match ->
                val open = match.range.last
                val close = file.closing(open)
                if (close < 0) null else (file.lineOf(open) + 1)..file.lineOf(close)
            }.toList()
    }

    private companion object {
        /** The escape hatch and the follows marker of the test scanner, which every comment may hold. */
        val SCANNER_DIRECTIVE = Regex("""code-slop: (allow|allow-file|follows)\b""")
    }
}
