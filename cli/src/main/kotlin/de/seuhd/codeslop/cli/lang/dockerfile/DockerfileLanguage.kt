package de.seuhd.codeslop.cli.lang.dockerfile

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * Dockerfile and Containerfile: a line that starts with `#` is a comment, and a `#` after an instruction belongs to its
 * arguments. The body of a heredoc, such as that of `RUN <<EOF`, is a string. It has no test convention.
 */
class DockerfileLanguage : LanguageAdapter {
    override val id = "dockerfile"
    override val names = listOf("Dockerfile", "Containerfile")
    override val extensions = setOf("dockerfile", "containerfile")
    override val fileNames = listOf("Dockerfile", "Containerfile")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = emptyList(),
            lineStartComments = true,
            heredocs = true
        )
}
