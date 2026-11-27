package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * Finds the comment groups of a source file with the lexer of its language and the conventions of its profile. A line
 * that holds only a valid exemption comment, as [exemptionComment] parses it, is no comment text.
 */
class CommentExtractor(
    private val syntax: CommentSyntax,
    private val exemptionComment: ExemptionComment
) {
    fun groups(file: SourceFile): List<CommentGroup> {
        val bodies = syntax.functionKeyword?.let { FunctionBodies(it, syntax.typeBraces).lines(file) }.orEmpty()
        val single =
            file.comments.map { span ->
                val raw = file.text.substring(span.range)
                val line = file.lineOf(span.start)
                val column = span.start - file.startOf(line)
                val lines = text(raw, file)
                val dropped = leading(raw, file)
                val shebang = span.start == 0 && raw.startsWith("#!")
                val directive = shebang || syntax.directives.any { it.containsMatchIn(raw) }
                CommentGroup(
                    line = line,
                    endLine = file.lineOf(maxOf(span.start, span.end - 1)),
                    kind = kind(raw, file),
                    lines = lines,
                    trailing = file.codeLines[line - 1].take(column).isNotBlank(),
                    directives = lines.map { directive },
                    exemptions = lines.map(::exempt),
                    textLine = line + dropped
                )
            }
        return merge(single).map { lead(it, file, bodies) }
    }

    /** Whether [line] holds an exemption comment or a follows marker and nothing else, which the rules leave out. */
    private fun exempt(line: String): Boolean =
        exemptionComment.parse(line).let { it != null && it !is ExemptionComment.Invalid && it.prefix.isBlank() }

    private fun kind(
        raw: String,
        file: SourceFile
    ): CommentGroup.Kind {
        val block = (file.language.syntax as? Syntax.CLike)?.blockDelimiters(raw)
        return when {
            syntax.docMarkers.any { raw.startsWith(it) } && raw != "/**/" -> CommentGroup.Kind.DOC
            block != null -> CommentGroup.Kind.BLOCK
            else -> CommentGroup.Kind.LINE
        }
    }

    private fun text(
        raw: String,
        file: SourceFile
    ): List<String> {
        val clike = file.language.syntax as? Syntax.CLike
        val block = clike?.blockDelimiters(raw)
        if (block != null) {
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

    /** The number of lines of a block comment before its first line of text, such as the line of its opening marker. */
    private fun leading(
        raw: String,
        file: SourceFile
    ): Int {
        val block = (file.language.syntax as? Syntax.CLike)?.blockDelimiters(raw) ?: return 0
        val inner = raw.removePrefix(block.first).removeSuffix(block.second).removePrefix("*")
        return inner
            .split('\n')
            .takeWhile {
                it
                    .trim()
                    .removePrefix("*")
                    .trim()
                    .isEmpty()
            }.size
            .takeIf {
                it < inner.split('\n').size
            } ?: 0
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
                        directives = last.directives + comment.directives,
                        exemptions = last.exemptions + comment.exemptions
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

                syntax.docHeader && header(file, group.line) -> {
                    CommentGroup.Kind.DOC
                }

                else -> {
                    group.kind
                }
            }
        return group.copy(kind = kind)
    }

    /** Whether only blank lines and a shebang on the first line come before [line]. */
    private fun header(
        file: SourceFile,
        line: Int
    ): Boolean =
        file.lines.take(line - 1).withIndex().all { (index, text) ->
            text.isBlank() || (index == 0 && text.startsWith("#!"))
        }

    /** Whether a comment after [code] documents it, such as a comment after a field. */
    private fun documents(code: String): Boolean =
        syntax.trailingDoc && syntax.trailingDocExcept?.containsMatchIn(code) != true
}
