package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Finding
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * `order-dependent-tests`: a file that starts a mock of the timers of node:test two or more times in a run. A test or a
 * subtest starts one, a `beforeEach` or `afterEach` one per test of its scope, and a `before`, a group, or the file
 * one. A loop or the callback of `forEach`, `map`, or `flatMap` doubles the count, and a skipped test counts, as its
 * skip is temporary. A reset leaves each pending timer at its place in the queue, so a timer that is cleared after the
 * reset removes a timer of a later mock. The imports of node:test name `mock` and the tests, and `t.test` is a subtest
 * when `t` is the first parameter of the function of a test or a hook.
 */
class NodeTestMockTimers : Detector {
    override val rule = "order-dependent-tests"
    override val profile = "typescript/node-test"

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> {
        val calls = NodeTestCalls(file)
        val mocks =
            file.calls
                .filter(calls::enables)
                .associateWith { calls.runs(it.link.index) }
                .filterValues { it > 0 }
        return if (mocks.values.sum() < 2) emptyList() else mocks.keys.map { Finding(it.line, MESSAGE) }.distinct()
    }

    private companion object {
        const val MESSAGE =
            "The file starts a mock of the timers two or more times, in tests, groups, or hooks. A timer that is " +
                "cleared after the reset of one mock removes a timer of a later mock. Stop the code under test, so " +
                "that it clears each timer, before each reset, and name the call in an exemption comment. Otherwise " +
                "share one mock of the file from before() to after() and let each test clear its timers, or give " +
                "each test a file of its own."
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

    /** Whether [call] enables a mock of the timers: the `mock` of node:test under any name, or a member `mock`. */
    fun enables(call: Call): Boolean {
        val links =
            call.chain.links
                .take(call.position + 1)
                .map { it.name }
        val receiver = links.dropLast(TIMERS.size).lastOrNull()
        val mock = if (links.size == TIMERS.size + 1) receiver?.let(::export) else receiver
        return links.takeLast(TIMERS.size) == TIMERS && mock == "mock"
    }

    /** How often the enable at the token [index] runs in a run of the file, with two for each pass of a loop. */
    fun runs(index: Int): Int {
        val owner = tokens.enclosings(index).firstOrNull { it in kinds }
        val runs = if (owner != null && kinds[owner] == Kind.EACH) scope(owner).sumOf(::passes) else 1
        return runs * passes(index)
    }

    private fun passes(index: Int): Int {
        val iterated = tokens.enclosings(index).any { tokens.isWord(it - 1, *ITERATIONS) }
        return if (iterated || file.loops.encloses(tokens[index].start)) 2 else 1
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
