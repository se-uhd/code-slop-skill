package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class TokensTest {
    private fun file(
        language: String,
        text: String
    ) = SourceFile("x", Languages.byId(language)!!, text)

    private fun texts(
        language: String,
        text: String
    ) = file(language, text).tokens.let { tokens -> tokens.indices.map { tokens[it].text } }

    @Test
    fun `leaves out comments and whitespace and keeps a string literal as one token with its content`() {
        val tokens = texts("kotlin", "val x = \"a b\" /* c */ + `d e`\n// f\n'g' + 1.5e3")

        assertThat(tokens).containsExactly("val", "x", "=", "a b", "+", "d e", "g", "+", "1.5e3")
    }

    @Test
    fun `reads raw strings, empty strings, and operators of several characters`() {
        val tokens = texts("kotlin", "a?.b ?: \"\" == \"\"\"q\"\"\" !! c::d")

        assertThat(tokens).containsExactly("a", "?.", "b", "?:", "", "==", "q", "!!", "c", "::", "d")
    }

    @Test
    fun `reads a dot after a number as a range or a member unless a digit follows`() {
        val tokens = texts("kotlin", "for (i in 1..10) 1.toString()")

        assertThat(tokens).containsExactly("for", "(", "i", "in", "1", "..", "10", ")", "1", ".", "toString", "(", ")")
    }

    @Test
    fun `keeps a slash as a symbol before a string and at the end of the text`() {
        val kotlin = texts("kotlin", "val half = total / \"2\".toInt()")

        assertThat(kotlin).containsExactly("val", "half", "=", "total", "/", "2", ".", "toInt", "(", ")")
        assertThat(texts("shell", "cd /")).containsExactly("cd", "/")
    }

    @Test
    fun `reads a string with four opening quotes, an unclosed string, and two adjacent strings`() {
        val swift = texts("swift", "f(#\"\"\"\na\n\"\"\"#)")

        assertThat(swift).containsExactly("f", "(", "\na\n", ")")
        assertThat(texts("kotlin", "f(\"ab")).containsExactly("f", "(", "ab")
        assertThat(texts("python", "x = \"a\"\"b\"")).containsExactly("x", "=", "a", "b")
    }

    @Test
    fun `reads a raw string that ends with a quote or opens with many hashes as one token`() {
        val kotlin = texts("kotlin", "f(\"\"\"a \"\"\"\", b)")
        val swift = texts("swift", "f(##\"\"\"\na\n\"\"\"##, ###\"b\"###)")

        assertThat(kotlin).containsExactly("f", "(", "a \"", ",", "b", ")")
        assertThat(swift).containsExactly("f", "(", "\na\n", ",", "b", ")")
    }

    @Test
    fun `reads the attributes of a JSX element as tokens and its text as none`() {
        val file = SourceFile("view.test.tsx", Languages.byId("typescript")!!, "x(<a href=\"/\">it's</a>)")
        val tokens = file.tokens.let { tokens -> tokens.indices.map { tokens[it].text } }

        assertThat(tokens).containsExactly("x", "(", "<", "a", "href", "=", "/", ">", "<", "/", "a", ">", ")")
    }

    @Test
    fun `reads a backtick without its close on the same line as a symbol`() {
        assertThat(texts("kotlin", "val `a = 1\n")).containsExactly("val", "`")
        assertThat(texts("swift", "let `a\nb` = 1")).containsExactly("let", "`", "a", "b", "`", "=", "1")
    }

    @Test
    fun `pairs the brackets and splits the arguments at the commas outside nested brackets`() {
        val tokens = file("kotlin", "f(a, g(b, c), [d, e])").tokens

        val arguments = tokens.arguments(1).map { range -> range.map { tokens[it].text } }

        assertThat(tokens.partner(1)).isEqualTo(tokens.size - 1)
        assertThat(arguments).containsExactly(
            listOf("a"),
            listOf("g", "(", "b", ",", "c", ")"),
            listOf("[", "d", ",", "e", "]")
        )
    }

    @Test
    fun `finds the opening bracket of the type arguments that a closing bracket ends, and none for a comparison`() {
        val nested = file("kotlin", "Map<String, List<Int>>").tokens
        val comparison = file("kotlin", "x > 1").tokens

        assertThat(listOf(nested.typeArgumentsStart(7), nested.typeArgumentsStart(8))).containsExactly(5, 1)
        assertThat(comparison.typeArgumentsStart(1)).isNull()
    }

    @Test
    fun `splits the arguments of a call in a file that ends with the start of type arguments`() {
        assertThat(file("typescript", "f(a, b); async <").tokens.arguments(1)).hasSize(2)
    }

    @Test
    fun `resolves the aliases of Kotlin imports and drops the companion`() {
        val imports =
            file(
                "kotlin",
                "import a.b.C as D\nimport x.y.Rating.Companion.MAX as LIMIT\nimport p.q.*\nimport e.F\n"
            ).imports

        assertThat(listOf("D.f", "LIMIT", "F", "G"))
            .map<String> { imports.resolve(it) }
            .containsExactly("a.b.C.f", "x.y.Rating.MAX", "e.F", "G")
    }

    @Test
    fun `resolves the names of Go imports, with an alias or by the last segment of the path`() {
        val imports = file("go", "import (\n\ttt \"testing\"\n\t\"github.com/x/require\"\n\t_ \"embed\"\n)\n").imports

        assertThat(listOf("tt.T", "require.True", "embed"))
            .map<String> { imports.resolve(it) }
            .containsExactly("testing.T", "github.com/x/require.True", "embed")
    }

    @Test
    fun `resolves the named, default, and namespace imports of TypeScript`() {
        val text =
            "import { setTimeout as wait, type Page } from \"node:timers/promises\";\n" +
                "import * as fs from \"fs\";\nimport base, { test } from \"@playwright/test\";\n"
        val imports = file("typescript", text).imports

        assertThat(listOf("wait", "Page", "fs.readFile", "base", "test"))
            .map<String> { imports.resolve(it) }
            .containsExactly(
                "timers/promises.setTimeout",
                "timers/promises.Page",
                "fs.readFile",
                "@playwright/test.default",
                "@playwright/test.test"
            )
    }

    @Test
    fun `follows a chain across line breaks before a dot and over calls, type arguments, and lambdas`() {
        val file =
            file("kotlin", "assertThrows<X> { f() }\nassertThat(x)\n    .describedAs(\"y\")\n    .isEqualTo(z)\n(w)")

        val chains =
            file.calls
                .map { it.chain }
                .distinctBy { it.start }
                .map { it.name }

        assertThat(chains).containsExactly("assertThrows", "f", "assertThat.describedAs.isEqualTo")
    }

    @Test
    fun `distinguishes a polling loop from a loop over a collection`() {
        val file =
            file(
                "go",
                "for !ok() {\n\twait()\n}\nfor _, c := range []struct{ n string }{{\"a\"}} {\n\tstep()\n}\n" +
                    "for _, c := range cs {\n\tif c {\n\t\tbreak\n\t}\n\tretry()\n}\n"
            )

        val polling = listOf("wait", "step", "retry").map { name -> file.loops.polling(file.text.indexOf(name)) }

        assertThat(polling).containsExactly(true, false, true)
    }

    @Test
    fun `finds the loops of shell, where only while, until, and a for with a guarded break poll`() {
        val file =
            file(
                "shell",
                "for i in 1; do\n  a\ndone\nwhile x; do b; done\nfor j in 1 2; do c; [ -f y ] && break; done\nd\n"
            )

        val polling = listOf(" a", " b", " c", "\nd").map { name -> file.loops.polling(file.text.indexOf(name) + 1) }

        assertThat(polling).containsExactly(false, true, true, false)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "kotlin: a; Map<B, C>()",
            "kotlin: body as Map<String, Any>",
            "kotlin: body as Map<kotlin.String, Any>",
            "kotlin: body as Map<String?, Any>",
            "kotlin: body as Map<*, Any>",
            "kotlin: body as Map<T & Any, Any>",
            "kotlin: body as? Map<String, (Int, Int) -> Unit>?",
            "kotlin: mapOf<String, List<Int>>(); 2",
            "kotlin: Pair<A, B>::class; C",
            "kotlin: Map<A<B, C>, D<E, F>>(); G<H, I>()",
            "kotlin: x as Outer<A, B>.Inner; y",
            "kotlin: Map<A, B>(); c; d > (e)",
            "kotlin: a < b; c > d",
            "kotlin: a < b; c > -d",
            "kotlin: a < b; c > +d",
            "kotlin: a < b; c > !d",
            "kotlin: a < 3; b > (c)",
            "kotlin: a < b; \"x\"; c > (d)",
            "kotlin: 0..<n; x > (y)",
            "kotlin: Map<\n    String,\n    Int\n>(); c",
            "kotlin: a; x as Map<\n    String,\n    Int\n>\n",
            "kotlin: a<b; c>d",
            "kotlin: a < b; \".\"; c > (d)",
            "kotlin: a > b; c < d; e",
            "kotlin: a < b; c < d; e > f",
            "kotlin: a[1, b",
            "kotlin: g(a < b); c > (d)",
            "go: a << b; c >> d",
            "go: a << b; c > (d)",
            "go: t; 1<<bits; value>>bits",
            "go: a < b; c > &d",
            "go: a < b; c > *d",
            "go: a < b; c > (d)",
            "go: a < b; c > ^d",
            "go: a<b; c>(d)",
            "swift: a < b; c > ~d",
            "swift: 0..<n; x > (y)",
            "swift: a < b; c > .zero",
            "swift: Dictionary<String, Int>.self; c",
            "typescript: a < n; b >> 2",
            "typescript: mask << n; x >>> 2",
            "typescript: a < b; 'x'; c > d",
            "typescript: a < b; 'x'.length; c > (d)",
            "typescript: a < b; k ? 'x' : 'y'; c > (d)",
            "typescript: a < b; c >> d; e > (f)",
            "typescript: a<<b; c>>d",
            "typescript: i < n; () => count > (limit); msg",
            "typescript: <T, U>(x: T) => x as U; y",
            "typescript: y; <T, U>(x: T) => x as U",
            "typescript: x as Map<string, 1 | 2>; y",
            "typescript: x as Handler<string, () => 'a'>; y",
            "typescript: x as Box<'a' & T, T extends 'b' ? 1 : 'c'>; y",
            "typescript: a < b; x => c > d",
            "typescript: x as Record<string, unknown>",
            "typescript: x as Map<string, () => void>; y",
            "typescript: x as Pick<User, 'id' | 'name'>; y",
            "typescript: x as Pick<'id', User>; y",
            "typescript: x as Map<A | B, C>; y",
            "typescript: x as Box<T extends U ? V : W, Y>; z",
            "typescript: <any>x; y > 3",
            "typescript: <number>x.length; limit > 3; msg",
            "typescript: async <T, U>(x: T) => x; y",
            "typescript: x as <T, U>(a: T) => U; y",
            "typescript: x as new <T, U>(a: T) => U; y",
            "typescript: x?.<T, U>(b); y",
            "typescript: x => <T, U>(y: T) => y; z",
            "typescript: function <T, U>(a: T) { return a }; y",
            "typescript: x satisfies <T, U>(a: T) => U; y",
            "typescript: x!<T, U>(b); y",
            "typescript: x()<T, U>(b); y",
            "typescript: x[0]<T, U>(b); y",
            "typescript: x<-1, U>(b); y",
            "typescript: x! < 3; y > 2",
            "typescript: x() < 3; y > 2",
            "typescript: x[0] < 3; y > 2",
            "typescript: {} < 3; y > 2",
            "typescript: x++ < 3; y > 2",
            "typescript: x-- < 3; y > 2",
            "typescript: x.new < 3; y > 2",
            "typescript: x?.as < 3; y > 2",
            "typescript: x.#new < 3; y > 2",
            "typescript: x.new <\n  y; z > 2",
            "typescript: x.#new <\n  y; z > 2",
            "typescript: async < 3; y > 2",
            "typescript: yield <T, U>(a: T) => a; y",
            "typescript: async <\n  T, U\n>(a: T) => a; y",
            "typescript: x as Array<number> < 3; y > 2",
            "kotlin: x[0]<b; c>(d)",
            "swift: x()<b; c>(d)",
            "typescript: sql<Row, Args>`select 1`; y",
            "typescript: a<b; c>3",
            "kotlin: a<b; c>3",
            "swift: a; <; c > d"
        ]
    )
    fun `splits arguments at the commas outside type arguments, but at each comma between comparisons`(row: String) {
        val [language, list] = row.split(": ", limit = 2)
        val arguments = list.split("; ")
        val tokens = file(language, "f(${arguments.joinToString()})").tokens

        assertThat(tokens.arguments(1).map(tokens::render))
            .isEqualTo(arguments.map { argument -> file(language, argument).tokens.let { it.render(it.indices) } })
    }
}
