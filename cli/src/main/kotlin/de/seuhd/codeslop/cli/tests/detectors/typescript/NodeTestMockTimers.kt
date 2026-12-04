package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * `order-dependent-tests`: two or more tests of a file that each enable a mock of the timers of node:test of their own.
 * A mock is `mock.timers.enable` or `t.mock.timers.enable` in a test, a subtest, or a `beforeEach` over two or more
 * tests. A reset leaves each pending timer at its old place in the queue, so a timer that a test clears after its reset
 * removes a timer of a later test. The code of a group, of `before`, or of the file runs once for all tests.
 */
class NodeTestMockTimers : Detector {
    override val rule = "order-dependent-tests"
    override val profile = "typescript/node-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val owners = Owners(file)
        val mocks =
            file.calls
                .filter(::enables)
                .associateWith { owners.tests(it.link.index) }
                .filterValues { it.isNotEmpty() }
        val tests = mocks.values.flatten().toSet()
        return if (tests.size < 2) emptyList() else mocks.keys.map { Finding(it.line, MESSAGE) }.distinct()
    }

    private fun enables(call: Call): Boolean =
        call.chain.links
            .take(call.position + 1)
            .map { it.name }
            .takeLast(MOCK.size) == MOCK

    private companion object {
        private val MOCK = listOf("mock", "timers", "enable")
        const val MESSAGE =
            "Two or more tests of the file enable a mock of the timers of their own, so a timer that one test " +
                "clears after its reset removes a timer of a later test. Stop the code under test, so that it clears " +
                "each timer, before the reset, and name the call in an exemption comment. Otherwise share " +
                "one mock from before() to after() and let each test clear its timers, or give each test a file of " +
                "its own."
    }
}

private class Owners(
    private val file: SourceFile
) {
    private enum class Kind { TEST, GROUP, EACH, HOOK }

    private val tokens = file.tokens

    private val kinds: Map<Int, Kind> =
        Script
            .chains(file)
            .flatMap { chain ->
                chain.links.indices.flatMap { position ->
                    val kind = kind(chain, position)
                    if (kind == null) emptyList() else chain.links[position].calls.map { it to kind }
                }
            }.toMap()

    fun tests(index: Int): Set<Int> {
        val owner = tokens.enclosings(index).firstOrNull { it in kinds }
        return when (owner?.let(kinds::get)) {
            Kind.TEST -> setOf(owner)
            Kind.EACH -> scope(owner)
            else -> emptySet()
        }
    }

    private fun scope(hook: Int): Set<Int> {
        val outer = tokens.enclosings(hook).firstOrNull { kinds[it] == Kind.TEST || kinds[it] == Kind.GROUP }
        val range = outer?.let { it..tokens.partner(it) } ?: tokens.indices
        return kinds.filter { (open, kind) -> kind == Kind.TEST && open in range && open != outer }.keys
    }

    private fun kind(
        chain: Chain,
        position: Int
    ): Kind? {
        val link = chain.links[position]
        val first = setOf(chain.links.first().name, Script.root(file, chain))
        val names = if (position == 0) first else setOf(link.name)
        val modified = position == 1 && link.name in MODIFIERS
        val named = { set: Set<String> -> names.any { it in set } || (modified && first.any { it in set }) }
        return when {
            named(TESTS) -> Kind.TEST
            named(GROUPS) -> Kind.GROUP
            "beforeEach" in names -> Kind.EACH
            names.any { it in HOOKS } -> Kind.HOOK
            else -> null
        }
    }

    private companion object {
        private val TESTS = setOf("test", "it")
        private val GROUPS = setOf("describe", "suite")
        private val HOOKS = setOf("before", "after", "afterEach")
        private val MODIFIERS = setOf("only", "skip", "todo")
    }
}
