package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Expressions
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Tokens
import de.seuhd.codeslop.cli.lang.forward
import de.seuhd.codeslop.cli.lang.group
import de.seuhd.codeslop.cli.lang.qualified
import de.seuhd.codeslop.cli.lang.word
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * `neverfail-test`: an integration test that mocks the class in its own name, or the implementation of that class with
 * the suffix `Impl`, such as `OrderService` in `OrderServiceIntegrationTest`. The name of the class or of its
 * superclass marks an integration test. A mock is a property with an annotation such as `@MockitoBean`, or a call such
 * as `mock<OrderService>()`.
 */
class JvmIntegrationTestMocksSubject : Detector {
    override val rule = "neverfail-test"
    override val profile = "kotlin/jvm"

    private data class Mock(
        val type: String,
        val index: Int
    )

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val mocks = properties(file) + calls(file)
        return integrations(file.tokens)
            .flatMap { [subject, range] ->
                mocks.filter { it.index in range && (it.type == subject || it.type == subject + "Impl") }
            }.map { DetectorIssue(file.tokens.line(it.index), "The integration test mocks ${it.type}, $FIX") }
            .distinct()
            .sortedBy { it.line }
    }

    private fun integrations(tokens: Tokens): List<Pair<String, IntRange>> =
        tokens.indices.filter { tokens.isWord(it, "class") }.mapNotNull { keyword ->
            val header =
                tokens
                    .forward(keyword + 1)
                    .takeWhile { !tokens.isSymbol(it, "{") && !tokens.isWord(it, "class") }
                    .toList()
            val subject = tokens.word(keyword + 1)?.replace(SUFFIX, "").orEmpty()
            val integrates = header.any { INTEGRATION.containsMatchIn(tokens.word(it).orEmpty()) }
            val open = header.lastOrNull()?.let { tokens.group(it).last + 1 }
            (subject to keyword..tokens.partner(open ?: keyword)).takeIf { integrates && subject.isNotEmpty() }
        }

    private fun properties(file: SourceFile): List<Mock> {
        val tokens = file.tokens
        return Kotlin.annotations(file).filter { it.simpleName in ANNOTATIONS }.mapNotNull { annotation ->
            tokens
                .forward(annotation.end)
                .takeWhile { !tokens.isSymbol(it, ":") }
                .firstOrNull { tokens.isWord(it, "val", "var", "class", "fun") }
                ?.takeIf { tokens.isWord(it, "val", "var") && tokens.isSymbol(it + 2, ":") }
                ?.let { it + 2 }
                ?.let { colon -> name(tokens, colon + 1)?.let { Mock(it, colon) } }
        }
    }

    private fun calls(file: SourceFile): List<Mock> =
        file.calls
            .filter { it.simpleName in CALLS && (it.position == 0 || it.chain.links[it.position - 1].name == MOCKITO) }
            .mapNotNull { call -> mocked(file.tokens, call)?.let { Mock(it, call.link.index) } }

    private fun mocked(
        tokens: Tokens,
        call: Call
    ): String? {
        val literal = call.arguments.firstOrNull()?.let { Expressions.classLiteral(tokens, it) }
        val type = call.link.typeArguments ?: literal
        return when {
            type != null -> name(tokens, type.first)
            call.rest.isEmpty() -> declared(tokens, call.chain.start)
            else -> null
        }
    }

    private fun declared(
        tokens: Tokens,
        value: Int
    ): String? {
        val type = value - 2
        val typed = tokens.isSymbol(type - 1, ":") || tokens.isSymbol(type - 1, ".")
        return tokens.word(type)?.takeIf { typed && tokens.isSymbol(type + 1, "=") }
    }

    private fun name(
        tokens: Tokens,
        type: Int
    ): String? = tokens.qualified(type).lastOrNull()?.let { tokens[it].text }

    private companion object {
        private val INTEGRATION = Regex("(?:IntegrationTests?|IT|ITCase)$")
        private val SUFFIX = Regex("(?:Integration)?(?:Tests?|IT|ITCase)$")
        private val ANNOTATIONS = setOf("MockitoBean", "MockBean", "MockkBean", "Mock", "MockK")
        private val CALLS = setOf("mock", "mockk", "mockkClass")
        const val MOCKITO = "Mockito"
        const val FIX = "the class that it integrates according to its name. Run the real component."
    }
}
