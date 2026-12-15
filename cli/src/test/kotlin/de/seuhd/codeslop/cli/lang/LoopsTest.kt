package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.go.GoLanguage
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.lang.swift.SwiftLanguage
import de.seuhd.codeslop.cli.lang.typescript.TypeScriptLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class LoopsTest {
    @ParameterizedTest(name = "{1}")
    @MethodSource("kotlinAndSwift", "typescript", "go", "shell")
    fun `finds whether the call to here lies in the body of a loop that waits for a condition`(
        language: LanguageAdapter,
        text: String,
        polling: Boolean
    ) {
        val file = SourceFile("a", language, text)

        assertThat(file.loops.polling(text.indexOf("here"))).isEqualTo(polling)
    }

    @Test
    fun `counts the header and the opening brace as part of the loop, and the code after it as outside`() {
        val text = "while (a) {\n}\nafter()"
        val file = SourceFile("a", KotlinLanguage(), text)

        assertThat(file.loops.polling(text.indexOf("while"))).isTrue()
        assertThat(file.loops.polling(text.indexOf('{'))).isTrue()
        assertThat(file.loops.polling(text.indexOf("after"))).isFalse()
    }

    @Test
    fun `finds a loop of any kind around an offset, also one over a collection that polls nothing`() {
        val text = "for (const x of xs) here(x);\n[1, 2].forEach((x) => {\n  inside(x);\n});\nafter();"
        val file = SourceFile("a.ts", TypeScriptLanguage(), text)

        assertThat(file.loops.repeats(text.indexOf("here"))).isTrue()
        assertThat(file.loops.polling(text.indexOf("here"))).isFalse()
        assertThat(file.loops.repeats(text.indexOf("inside"))).isTrue()
        assertThat(file.loops.repeats(text.indexOf("after"))).isFalse()
        assertThat(file.loops.repeats(text.length)).isFalse()
    }

    @Test
    fun `does not take a member named for, while, or do for a loop, or a do loop with false for a repeated one`() {
        val members = "const key = Symbol.for(\"launcher\")\nfirst()\nstream.do(log); second()\nx.while(y)\nthird()"
        val once = "do {\n  once()\n} while (false)\nfor (const x of xs) {\n  do {\n    nested()\n  } while (false)\n}"
        val membersFile = SourceFile("a.ts", TypeScriptLanguage(), members)
        val onceFile = SourceFile("b.ts", TypeScriptLanguage(), once)

        assertThat(listOf("first", "second", "third").map { membersFile.loops.repeats(members.indexOf(it)) })
            .containsOnly(false)
        assertThat(membersFile.loops.polling(members.indexOf("second"))).isFalse()
        assertThat(onceFile.loops.repeats(once.indexOf("once"))).isFalse()
        assertThat(onceFile.loops.repeats(once.indexOf("nested"))).isTrue()
    }

    @Test
    fun `counts the last token of a file as part of its loop, and an offset past the end as outside`() {
        val text = "while (a) {\n    wait()\n}"
        val file = SourceFile("a", KotlinLanguage(), text)

        assertThat(file.loops.polling(text.lastIndexOf('}'))).isTrue()
        assertThat(file.loops.polling(text.length)).isFalse()
        assertThat(SourceFile("a", KotlinLanguage(), "").loops.polling(0)).isFalse()
    }

    companion object {
        @JvmStatic
        fun kotlinAndSwift(): List<Arguments> {
            val kotlin = KotlinLanguage()
            val swift = SwiftLanguage()
            return listOf(
                Arguments.of(kotlin, "while (a) {\n    if (b) {\n        here()\n    }\n}", true),
                Arguments.of(kotlin, "do {\n    here()\n} while (a)", true),
                Arguments.of(kotlin, "for (x in xs) {\n    if (done) break\n    here()\n}", true),
                Arguments.of(kotlin, "for (x in xs) {\n    here()\n}", false),
                Arguments.of(kotlin, "repeat(3) {\n    here()\n}", false),
                Arguments.of(kotlin, "for (i = 0; i < n; i++) {\n    here()\n}", false),
                Arguments.of(kotlin, "for (x in xs) {\n}\nhere()", false),
                Arguments.of(kotlin, "if (a) {\n} else {\n    here()\n}", false),
                Arguments.of(kotlin, "xs.forEach {\n    here()\n}", false),
                Arguments.of(kotlin, "for (x in xs) println(\"{\")\nhere()", false),
                Arguments.of(kotlin, "repeat(3) {\n    if (ready()) return\n    here()\n}", true),
                Arguments.of(kotlin, "repeat(3) {\n    if (ready()) return@repeat\n    here()\n}", false),
                Arguments.of(kotlin, "xs.forEach {\n    if (it.done) return\n    here()\n}", true),
                Arguments.of(kotlin, "while (ready()) {\n    xs.forEach { here(it) }\n}", false),
                Arguments.of(kotlin, "do {\n    poll()\n} while (busy())\nhere()", false),
                Arguments.of(kotlin, "for (x in xs) if (here(x)) break", true),
                Arguments.of(kotlin, "while (busy()) wait(here())", true),
                Arguments.of(kotlin, "while (busy()) wait()\nhere()", false),
                Arguments.of(kotlin, "while (here())", false),
                Arguments.of(kotlin, "while (a) {\n    here()", false),
                Arguments.of(swift, "while !ready() {\n    poll()\n    here()\n}", true),
                Arguments.of(swift, "repeat {\n    here()\n} while busy()", true),
                Arguments.of(swift, "do {\n    here()\n} catch {\n}", false),
                Arguments.of(kotlin, "do {\n    here()\n} while (false)", false),
                Arguments.of(kotlin, "do { here() } while (falsy())", true),
                Arguments.of(swift, "repeat {\n    here()\n} while false", false),
                Arguments.of(kotlin, "while (true) {\n    here()\n    break\n}", false),
                Arguments.of(kotlin, "while (true) {\n    here(); return\n}", false),
                Arguments.of(kotlin, "while (true) { break }\nhere()", false),
                Arguments.of(kotlin, "while (true) {\n    here()\n    if (done()) break\n}", true),
                Arguments.of(kotlin, "while (true) {\n    here()\n    if (done())\n        break\n}", true),
                Arguments.of(kotlin, "while (true) {\n    here()\n    if (done()) {\n        break\n    }\n}", true),
                Arguments.of(kotlin, "while (true) {\n    here()\n    x ?: break\n}", true),
                Arguments.of(kotlin, "while (true) {\n    here()\n    if (a) poll() else\n        break\n}", true),
                Arguments.of(kotlin, "while (true) {\n    if (skip()) continue\n    here()\n    break\n}", true),
                Arguments.of(kotlin, "while (true) {\n    here()\n    return@while\n}", true),
                Arguments.of(kotlin, "repeat(3) {\n    here()\n    return\n}", false),
                Arguments.of(kotlin, "for (i in 0 until n) {\n    if (here(i)) break\n}", true)
            )
        }

        @JvmStatic
        fun typescript(): List<Arguments> {
            val typescript = TypeScriptLanguage()
            return listOf(
                Arguments.of(
                    typescript,
                    "for await (const chunk of stream) {\n  if (chunk.done) break\n  here()\n}",
                    true
                ),
                Arguments.of(typescript, "for (let i = 0; ; i++) {\n  here()\n}", true),
                Arguments.of(typescript, "for (start(); !finished(); tick()) {\n  here()\n}", true),
                Arguments.of(
                    typescript,
                    "for (const f of files.filter((f) => { const name = basename(f); " +
                        "return !name.startsWith(\".\"); })) {\n  here()\n}",
                    false
                ),
                Arguments.of(
                    typescript,
                    "for (const id of ids) {\n  const item = items.find((x) => { return x.id === id })\n  here()\n}",
                    false
                ),
                Arguments.of(
                    typescript,
                    "for (const x of xs) {\n  function check(y) {\n    return y > 0\n  }\n  here()\n}",
                    false
                ),
                Arguments.of(typescript, "while (!ready()) {\n  items.forEach((item) => here(item))\n}", false),
                Arguments.of(typescript, "for (let i = 0; i < 100 && emitted.length === 0; i++) await here()", true),
                Arguments.of(typescript, "for (let i = 0; ready || i < 3; i++) here()", true),
                Arguments.of(typescript, "for (let i: number = 0; i < 3 && sent.i === 0; i++) here()", true),
                Arguments.of(typescript, "for (let i = 0; i < 3 && sent?.i === 0; i++) here()", true),
                Arguments.of(typescript, "for (; i < 3 && j < 3; i++) here()", true),
                Arguments.of(typescript, "for (let i = 0; i < cases.length; i++) {\n  here()\n}", false),
                Arguments.of(typescript, "for (let i = 0; i < n && cases[i].ok; i++) {\n  here()\n}", false),
                Arguments.of(typescript, "for (let i = 0; i < n && n > i; i++) here()", false),
                Arguments.of(typescript, "for (let i = 0, n = 3; i < n && n > 1; i++) here()", false),
                Arguments.of(typescript, "for (let i = 0; i < limits[a && b]; i++) here()", false),
                Arguments.of(typescript, "for (let i = 0; i < \"a && b\".length; i++) here()", false)
            )
        }

        @JvmStatic
        fun go(): List<Arguments> {
            val go = GoLanguage()
            return listOf(
                Arguments.of(
                    go,
                    "for _, tc := range cases {\n\tt.Run(tc.name, func(t *testing.T) {\n" +
                        "\t\tif tc.skip {\n\t\t\treturn\n\t\t}\n\t})\n\there()\n}",
                    false
                ),
                Arguments.of(go, "for !ready() {}\nif ok {\n\there()\n}", false),
                Arguments.of(
                    go,
                    "func TestCart(t *testing.T) {\n\tfor _, c := range cases {\n\t\there()\n\t}\n}",
                    false
                ),
                Arguments.of(
                    go,
                    "for _, c := range []string{\"a\", \"b\"} {\n\tif c == x {\n\t\tbreak\n\t}\n\there()\n}",
                    true
                ),
                Arguments.of(go, "for i := 0; i < 3; i++ {\n\there()\n}", false),
                Arguments.of(go, "for {\n\there()", false),
                Arguments.of(go, "for {\n\there(time.Second)\n\tbreak\n}", false),
                Arguments.of(go, "for {\n\there()\n\tif done() {\n\t\tbreak\n\t}\n}", true),
                Arguments.of(go, "for {\n\tselect {\n\tcase <-done:\n\t\treturn\n\tdefault:\n\t}\n\there()\n}", true),
                Arguments.of(go, "for i := 0; i < 100 && count == 0; i++ {\n\there()\n}", true),
                Arguments.of(go, "for i, j := 0, n; i < j && n > 0; i++ {\n\there()\n}", true),
                Arguments.of(go, "for i, j := 0, n; i < j || j > 3; i, j = i+1, j-1 {\n\there()\n}", false)
            )
        }

        @JvmStatic
        fun shell(): List<Arguments> {
            val shell = ShellLanguage()
            return listOf(
                Arguments.of(shell, "while read l\ndo\n  here\ndone", true),
                Arguments.of(shell, "for f in a b; do\n  [ -f ready ] && break\n  here\ndone", true),
                Arguments.of(shell, "for f in a b; do\n  here\ndone", false),
                Arguments.of(shell, "for f in a b; do\n  echo\ndone\nhere", false),
                Arguments.of(shell, "if a; then\n  here\nfi", false),
                Arguments.of(shell, "echo \"a do it\"\nhere", false),
                Arguments.of(shell, "echo retry while the server starts, do not stop it\nhere\necho done", false),
                Arguments.of(shell, "while true\ndo\n  here\n", false),
                Arguments.of(shell, "while true; do\n  here\n  break\ndone", false),
                Arguments.of(shell, "while true; do here; break; done", false),
                Arguments.of(shell, "while true; do\n  here\n  if ready; then\n    break\n  fi\ndone", true),
                Arguments.of(shell, "while true; do\n  here\n  [ -f x ] && break\ndone", true),
                Arguments.of(shell, $$"while true; do\n  case $x in\n    a) break ;;\n  esac\n  here\ndone", true),
                Arguments.of(shell, "while true; do\n  ( here; exit 0 )\ndone", true),
                Arguments.of(shell, "while true; do\n  [ -f skip ] && continue\n  here\n  break\ndone", true),
                Arguments.of(shell, "for f in a; do\n  here\n  break\ndone", false),
                Arguments.of(shell, "while true; do\n  if ready; then\n    here\n  fi\n  break\ndone", false),
                Arguments.of(shell, "while true; do\n  ( here )\n  break\ndone", false),
                Arguments.of(shell, $$"while true; do\n  case $x in\n    a) here ;;\n  esac\n  break\ndone", false),
                Arguments.of(shell, "for ((i = 0; i < 100 && count == 0; i++)); do\n  here\ndone", true),
                Arguments.of(shell, "for ((;;)); do\n  here\ndone", true),
                Arguments.of(shell, "for ((i = 0; i < 3; i++)); do\n  here\ndone", false),
                Arguments.of(shell, $$"for ((i = 0; $i < 3 && $i != 1; i++)); do here; done", false)
            )
        }
    }
}
