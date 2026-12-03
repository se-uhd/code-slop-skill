package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** `LoopRows` gives the values of the rows of a destructuring loop whose names a compared value reads. */
class LoopRowsTest {
    private fun rows(
        text: String,
        compared: String
    ): List<String> {
        val file = SourceFile("a.test.ts", Languages.of("a.test.ts") { text }!!, text)
        val values = Regex(Regex.escape(compared)).findAll(text).map { it.range }.toList()
        return LoopRows.of(file, values).map { text.substring(it) }
    }

    @Test
    fun `reads the rows of a declared array at the positions that a check reads, also through a type`() {
        val text =
            "const cases: [string, RegExp][] = [\n  ['a.txt', /outside/],\n  ['b.zip', /not listed/],\n  ['c'],\n]\n" +
                "for (const [path, reason] of cases) {\n  assert.ok(reason.test(send(path)))\n}\n"

        assertThat(
            rows(text, "reason.test(send(path))")
        ).containsExactly("'a.txt'", "/outside/", "'b.zip'", "/not listed/", "'c'")
    }

    @Test
    fun `reads an array literal after of, a loop without a declaration and without braces, and no other name`() {
        val literal =
            "for ([name, text] of [['a', 'one two three'], ['b', 'four five six']])\n  assert.equal(out(name), text)\n"
        val unread = "for (const [name, text] of [['a', 'one two three']]) { log(text) }\nassert.equal(out(), text)\n"

        assertThat(
            rows(literal, "assert.equal(out(name), text)")
        ).containsExactly("'a'", "'one two three'", "'b'", "'four five six'")
        assertThat(rows(unread, "assert.equal(out(), text)")).isEmpty()
    }

    @Test
    fun `reads nothing of an iterable without a declared array, of a plain loop, or of a loop at the end of a file`() {
        val undeclared = "for (const [name, text] of load()) { assert.equal(out(name), text) }\n"
        val named = "const cases = load()\nfor (const [name, text] of cases) { assert.equal(out(name), text) }\n"
        val plain = "for (const row of [['a', 'b']]) { assert.equal(out(row), 'b') }\n"
        val open = "const cases = [['a', 'b']]\nfor (const [name, text] of cases)"

        assertThat(rows(undeclared, "assert.equal(out(name), text)")).isEmpty()
        assertThat(rows(named, "assert.equal(out(name), text)")).isEmpty()
        assertThat(rows(plain, "assert.equal(out(row), 'b')")).isEmpty()
        assertThat(rows(open, "for")).isEmpty()
    }
}
