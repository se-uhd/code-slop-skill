package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.firstAfter
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.word

internal object TestifyAssertions {
    private val PACKAGES = setOf("github.com/stretchr/testify/assert", "github.com/stretchr/testify/require")
    private const val SUITE = "github.com/stretchr/testify/suite"
    private val NAMES = setOf("assert", "require")
    private val OBJECTS = setOf("Assert", "Require")

    /**
     * The arguments of the testify assertion [call] after its `t`, or null when [call] is not a testify assertion. Such
     * an assertion is a function of `assert` or `require`, a method of the object that `assert.New(t)` returns, or a
     * method of a suite or of its `Require()`.
     */
    fun arguments(
        file: SourceFile,
        call: Call,
        objects: Objects = Objects.of(file)
    ): List<IntRange>? {
        val links = call.chain.links
        val root = links.first().name
        val suite = objects.suites.any { [name, body] -> name == root && call.link.index in body }
        return when (call.position) {
            1 if packaged(file, root) -> call.arguments.drop(1)
            1 if (root in objects.held || suite) -> call.arguments
            2 if suite && owner(call) -> call.arguments
            else -> null
        }
    }

    /**
     * The arguments of each testify assertion in [file] from its message on. A call with a lowercase name is none,
     * because Go exports only a name with an uppercase first letter.
     */
    fun messages(file: SourceFile): List<IntRange> {
        val objects = Objects.of(file)
        return file.calls.filter { it.simpleName.firstOrNull()?.isUpperCase() == true }.flatMap { call ->
            val signature = AssertionSignatures.of(file.language.id, call.simpleName, testify = true)
            arguments(file, call, objects).orEmpty().drop(signature.size)
        }
    }

    private fun packaged(
        file: SourceFile,
        root: String
    ): Boolean = file.imports.resolve(root) in PACKAGES || (!file.imports.binds(root) && root in NAMES)

    private fun owner(call: Call): Boolean {
        val owner = call.chain.links[1]
        return owner.name in OBJECTS && owner.calls.size == 1 && call.chain.arguments(owner).isEmpty()
    }

    class Objects(
        val held: Set<String>,
        val suites: List<Pair<String, IntRange>>
    ) {
        companion object {
            fun of(file: SourceFile): Objects {
                val tokens = file.tokens
                val held =
                    file.calls
                        .asSequence()
                        .filter { it.position == 1 && it.simpleName == "New" && it.rest.isEmpty() }
                        .filter {
                            file.imports.resolve(
                                it.chain.links
                                    .first()
                                    .name
                            ) in PACKAGES ||
                                it.chain.links
                                    .first()
                                    .name in NAMES
                        }.filter {
                            tokens.isSymbol(
                                it.chain.start - 1,
                                ":="
                            ) || tokens.isSymbol(it.chain.start - 1, "=")
                        }.mapNotNull { tokens.word(it.chain.start - 2) }
                        .toSet()
                val types = suiteTypes(file)
                val suites =
                    tokens.indices
                        .filter { tokens.isWord(it, "func") && tokens.isSymbol(it + 1, "(") }
                        .mapNotNull { start -> method(tokens, start, types) }
                return Objects(held, suites)
            }

            private fun suiteTypes(file: SourceFile): Set<String> {
                val tokens = file.tokens
                return tokens.indices
                    .filter { tokens.isWord(it, "type") && tokens.isWord(it + 2, "struct") }
                    .filter { type ->
                        val struct = type + 2
                        val body = if (tokens.isSymbol(struct + 1, "{")) tokens.inside(struct + 1) else IntRange.EMPTY
                        body.any { index ->
                            tokens.isSymbol(index, ".") && tokens.isWord(index + 1, "Suite") &&
                                file.imports.resolve(tokens[index - 1].text) == SUITE
                        }
                    }.mapNotNull { tokens.word(it + 1) }
                    .toSet()
            }

            private fun method(
                tokens: Tokens,
                start: Int,
                types: Set<String>
            ): Pair<String, IntRange>? {
                val receiver = tokens.inside(start + 1)
                val name = receiver.firstOrNull()?.let { tokens.word(it) } ?: return null
                val type = receiver.lastOrNull()?.let { tokens.word(it) }
                val open =
                    tokens.firstAfter(
                        tokens.partner(start + 1)
                    ) { tokens.isSymbol(it, "{") || tokens.isWord(it, "func") }
                return if (type in types && open != null && tokens.isSymbol(open, "{")) {
                    name to (open..tokens.partner(open))
                } else {
                    null
                }
            }
        }
    }
}
