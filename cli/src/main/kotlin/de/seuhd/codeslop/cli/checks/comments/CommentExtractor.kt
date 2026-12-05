package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * Finds the comment groups of a source file with the lexer of its language and the conventions of its profile. The
 * lines of a valid exemption comment that starts the text of its line, as [exemptionComment] parses it, are no comment
 * text. A group can be the license notice of the file. The comments of a program of another language in the file, such
 * as an awk program in a shell script, follow the conventions of that language from [programSyntax]. No comment of a
 * program documents the file.
 */
class CommentExtractor(
    private val syntax: CommentSyntax,
    private val exemptionComment: ExemptionComment,
    private val programSyntax: (LanguageAdapter) -> CommentSyntax = { CommentSyntax.of(it.id, emptyList()) }
) {
    /** The comment groups of [file] and of the programs in it, in the order of their lines. */
    fun groups(file: SourceFile): List<CommentGroup> {
        val own = groups(file, syntax)
        val first = own.firstOrNull { it.text.joinToString("").isNotBlank() }
        val programs = file.programs.flatMap { groups(it, programSyntax(it.language).copy(docHeader = false)) }
        return (
            own.map {
                it.copy(
                    license = LicenseNotice.holds(it.text, it === first)
                )
            } + programs
        ).sortedBy { it.line }
    }

    private fun groups(
        file: SourceFile,
        syntax: CommentSyntax
    ): List<CommentGroup> {
        val bodies = syntax.bodies(file)
        val exempt = exempt(file)
        val single =
            file.comments.map { span ->
                val raw = file.text.substring(span.range)
                val line = file.lineOf(span.start)
                val column = span.start - file.startOf(line)
                val texts = text(raw, file, syntax)
                val lines = texts.map { it.first }
                val dropped = leading(raw, file)
                val shebang = span.start == 0 && raw.startsWith("#!")
                val directive = shebang || syntax.directives.any { it.containsMatchIn(raw) }
                CommentGroup(
                    line = line,
                    endLine = file.lineOf(maxOf(span.start, span.end - 1)),
                    kind = kind(raw, file, syntax),
                    lines = lines,
                    trailing = file.codeLines[line - 1].take(column).isNotBlank(),
                    directives = lines.map { directive },
                    exemptions = lines.indices.map { line + dropped + it in exempt },
                    textLines = lines.indices.map { line + dropped + it },
                    indents = texts.map { it.second }
                )
            }
        return merge(single).map { lead(it, file, syntax, bodies) }
    }

    private fun exempt(file: SourceFile): Set<Int> =
        exemptionComment
            .directives(file)
            .filter { it.directive !is ExemptionComment.Invalid && it.directive.prefix.isBlank() }
            .flatMap { it.first..it.last }
            .toSet()

    private fun kind(
        raw: String,
        file: SourceFile,
        syntax: CommentSyntax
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
        file: SourceFile,
        syntax: CommentSyntax
    ): List<Pair<String, String>> {
        val clike = file.language.syntax as? Syntax.CLike
        val block = clike?.blockDelimiters(raw)
        if (block != null) {
            val inner = raw.removePrefix(block.first).removeSuffix(block.second).removePrefix("*")
            return inner
                .split('\n')
                .map {
                    val trimmed = it.trimStart()
                    val rest = if (trimmed.startsWith("*")) trimmed.drop(1) else it
                    rest.trim() to rest.takeWhile(Char::isWhitespace)
                }.dropWhile { it.first.isEmpty() }
                .dropLastWhile { it.first.isEmpty() }
        }
        val markers =
            buildList {
                addAll(syntax.docMarkers)
                addAll(clike?.lineComments.orEmpty())
                addAll(listOf("#"))
            }
        val lines = raw.split('\n')
        return lines.mapIndexed { index, line ->
            val own = if (index == 0) line else line.trimStart()
            val marker = markers.filter { own.startsWith(it) }.maxByOrNull { it.length }.orEmpty()
            val rest = own.removePrefix(marker).let { if (index < lines.lastIndex) it.removeSuffix("\\") else it }
            val text = if (rest.firstOrNull()?.isWhitespace() == true) rest.drop(1) else rest
            text to rest.takeWhile(Char::isWhitespace)
        }
    }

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

    private fun merge(comments: List<CommentGroup>): List<CommentGroup> =
        comments.fold(mutableListOf()) { groups, comment ->
            val last = groups.lastOrNull()
            if (last != null && joins(last, comment)) {
                groups[groups.lastIndex] =
                    last.copy(
                        endLine = comment.endLine,
                        lines = last.lines + comment.lines,
                        directives = last.directives + comment.directives,
                        exemptions = last.exemptions + comment.exemptions,
                        textLines = last.textLines + comment.textLines,
                        indents = last.indents + comment.indents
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

    private fun lead(
        group: CommentGroup,
        file: SourceFile,
        syntax: CommentSyntax,
        bodies: List<IntRange>
    ): CommentGroup {
        val next = file.lines.getOrNull(group.endLine).orEmpty()
        val placed =
            group.kind == CommentGroup.Kind.LINE || (group.kind == CommentGroup.Kind.BLOCK && syntax.docBlocks)
        val kind =
            when {
                !placed || bodies.any { group.line in it } -> {
                    group.kind
                }

                group.trailing -> {
                    if (documents(syntax, file.lines[group.line - 1])) CommentGroup.Kind.DOC else group.kind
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

    private fun header(
        file: SourceFile,
        line: Int
    ): Boolean =
        file.lines.take(line - 1).withIndex().all { (index, text) ->
            text.isBlank() || (index == 0 && text.startsWith("#!")) || syntax.prolog?.containsMatchIn(text) == true
        }

    private fun documents(
        syntax: CommentSyntax,
        code: String
    ): Boolean = syntax.trailingDoc && syntax.trailingDocExcept?.containsMatchIn(code) != true
}
