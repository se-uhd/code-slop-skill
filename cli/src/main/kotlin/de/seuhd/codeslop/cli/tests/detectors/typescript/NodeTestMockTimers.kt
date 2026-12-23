package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.DetectorIssue
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * `order-dependent-test`: a file that enables the node:test mock timers two or more times per run. A test, a subtest,
 * a `before`, a group, or the file enables them once, and a `beforeEach` or `afterEach` once per test in its scope. A
 * loop or a `forEach`, `map`, or `flatMap` callback doubles the count, and a skipped test counts, as its skip is
 * temporary. A reset keeps each pending timer in the queue, so clearing a timer after the reset removes a timer of a
 * later mock. The imports from node:test identify `mock` and the test functions, and `t.test` is a subtest when `t` is
 * the first parameter of a test or hook function.
 */
class NodeTestMockTimers : Detector {
    override val rule = "order-dependent-test"
    override val profile = "typescript/node-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> {
        val calls = NodeTestCalls(file)
        val mocks =
            file.calls
                .filter(calls::enables)
                .associateWith { calls.runs(it.link.index) }
                .filterValues { it > 0 }
        return if (mocks.values.sum() <
            2
        ) {
            emptyList()
        } else {
            mocks.keys.map { DetectorIssue(it.line, MESSAGE) }.distinct()
        }
    }

    private companion object {
        const val MESSAGE =
            "The file enables the mock timers two or more times, in tests, groups, or hooks. Clearing a timer after " +
                "one mock is reset removes a timer of a later mock. Before each reset, stop the system under test so " +
                "that it clears its timers, and name the call in a suppression comment. Otherwise, enable one mock " +
                "for the file from before() to after() and let each test clear its timers, or move each test to a " +
                "file of its own."
    }
}

private class NodeTestCalls(
    private val file: SourceFile
) {
    private enum class Kind { TEST, GROUP, EACH, ONCE }

    private val tokens = file.tokens

    private val kinds: Map<Int, Kind> =
        buildMap {
            for (chain in Script.chains(file)) {
                chain.links.forEachIndexed { position, link ->
                    kind(chain, position, this)?.let { kind -> link.calls.forEach { put(it, kind) } }
                }
            }
        }

    /** Whether [call] is `mock.timers.enable` on the node:test `mock` under any import name, or on a member `mock`. */
    fun enables(call: Call): Boolean {
        val links =
            call.chain.links
                .take(call.position + 1)
                .map { it.name }
        val receiver = links.dropLast(TIMERS.size).lastOrNull()
        val mock = if (links.size == TIMERS.size + 1) receiver?.let(::export) else receiver
        return links.takeLast(TIMERS.size) == TIMERS && mock == "mock"
    }

    /** How often the `enable` call at the token [index] runs in one run of the file, counting a loop as two passes. */
    fun runs(index: Int): Int {
        val owner = tokens.enclosings(index).firstOrNull { it in kinds }
        val runs = if (owner != null && kinds[owner] == Kind.EACH) scope(owner).sumOf(::passes) else 1
        return runs * passes(index)
    }

    private fun passes(index: Int): Int {
        val iterated = tokens.enclosings(index).any { tokens.isWord(it - 1, *ITERATIONS) }
        return if (iterated || file.loops.repeats(tokens[index].start)) 2 else 1
    }

    private fun scope(hook: Int): Set<Int> {
        val outer = tokens.enclosings(hook).firstOrNull { kinds[it] == Kind.TEST || kinds[it] == Kind.GROUP }
        return kinds
            .filter { (open, kind) -> kind == Kind.TEST && (outer == null || outer in tokens.enclosings(open)) }
            .keys
    }

    private fun kind(
        chain: Chain,
        position: Int,
        known: Map<Int, Kind>
    ): Kind? {
        val first = chain.links.first()
        return when (position) {
            0 -> export(first.name)?.let(KINDS::get)
            1 -> member(first, chain.links[1].name, known)
            else -> null
        }
    }

    private fun member(
        receiver: Chain.Link,
        name: String,
        known: Map<Int, Kind>
    ): Kind? {
        val export = export(receiver.name)
        return when {
            name in MODIFIERS -> export?.let(KINDS::get)
            export == "test" -> KINDS[name]
            context(receiver, known) -> KINDS[name]
            else -> null
        }
    }

    private fun context(
        link: Chain.Link,
        known: Map<Int, Kind>
    ): Boolean =
        tokens.enclosings(link.index).any { open ->
            open in known &&
                tokens.arguments(open).lastOrNull()?.let { Script.parameters(tokens, it).firstOrNull() } == link.name
        }

    private fun export(name: String): String? {
        val resolved = file.imports.resolve(name)
        return when {
            !file.imports.binds(name) -> name
            resolved.substringBefore('.') != MODULE -> null
            resolved == "$MODULE.default" -> "test"
            else -> resolved.substringAfter('.', "")
        }
    }

    private companion object {
        private const val MODULE = "test"
        private val TIMERS = listOf("timers", "enable")
        private val KINDS =
            mapOf(
                "test" to Kind.TEST,
                "it" to Kind.TEST,
                "describe" to Kind.GROUP,
                "suite" to Kind.GROUP,
                "beforeEach" to Kind.EACH,
                "afterEach" to Kind.EACH,
                "before" to Kind.ONCE,
                "after" to Kind.ONCE
            )
        private val MODIFIERS = setOf("only", "skip", "todo")
        private val ITERATIONS = arrayOf("forEach", "map", "flatMap")
    }
}
