package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.typescript.TypeScriptLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class JsxLexerTest {
    private class Parts(
        val code: String,
        val comments: List<String>,
        val strings: List<String>
    )

    private fun lex(
        text: String,
        path: String = "view.test.tsx"
    ): Parts {
        val result = Lexer.lex(text, TypeScriptLanguage().syntax, path)
        return Parts(
            result.code,
            result.comments.map { text.substring(it.range) },
            result.strings.map { text.substring(it.range) }
        )
    }

    private fun blanked(
        text: String,
        vararg parts: String
    ): String = parts.fold(text) { rest, part -> rest.replace(part, " ".repeat(part.length)) }

    @Test
    fun `blanks the text of an element, so that neither an apostrophe opens a string nor a closing tag a regex`() {
        val text = "render(<p>it's</p>); f() // after\n"

        val parts = lex(text)

        assertThat(parts.comments).containsExactly("// after")
        assertThat(parts.strings).isEmpty()
        assertThat(parts.code).isEqualTo(blanked(text, "it's", "// after"))
    }

    @Test
    fun `reads the strings of attributes as string literals and the expressions in braces as code`() {
        val parts = lex("x = <a href=\"/x\" title='y' onClick={() => f(\"z\") /* c */} {...rest} disabled />; // d\n")

        assertThat(parts.strings).containsExactly("/x", "y", "z")
        assertThat(parts.comments).containsExactly("/* c */", "// d")
        assertThat(parts.code).contains("onClick={() => f(\" \")        } {...rest} disabled />;")
    }

    @Test
    fun `reads nested elements, fragments, and expressions in the children, where a comment marker is text`() {
        val text = "x = <><ul>{items.map((i) => <li key={i}>{i} // text</li>)}</ul>{/* note */}</> // after\n"

        val parts = lex(text)

        assertThat(parts.comments).containsExactly("/* note */", "// after")
        assertThat(parts.code).isEqualTo(blanked(text, "// text", "/* note */", "// after"))
    }

    @Test
    fun `reads an attribute string over several lines and an element as the value of an attribute`() {
        val parts = lex("x = <A label=\"a\nb\" icon=<B /> />; // c\n")

        assertThat(parts.strings).containsExactly("a\nb")
        assertThat(parts.comments).containsExactly("// c")
    }

    @Test
    fun `reads an element after return, an arrow, a condition, and a comma`() {
        val text = "return <a>it's</a>\nconst f = () => <b>don't</b>\nok ? <c>'</c> : [<d>'</d>, <e>'</e>] // f\n"

        assertThat(lex(text).comments).containsExactly("// f")
        assertThat(lex(text).strings).isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "const f = <T,>(x: T) => x; // c\n",
            "type F = <T>(x: T) => T; // c\n",
            "const g = <T extends object>(x: T) => x; // c\n",
            "x = <div; // c\n",
            "x = <p>a }</p>; // c\n",
            "x = <p>a</q>; // c\n",
            "x = <p a=b>c</p>; // c\n",
            "x = <p {a>c</p>; // c\n",
            "x = <p>{a</p>; // c\n",
            "x = a <b> c; // c\n",
            "x = a <<b; // c\n"
        ]
    )
    fun `reads a less-than sign that does not start an element as a symbol`(text: String) {
        val parts = lex(text)

        assertThat(parts.code).isEqualTo(blanked(text, "// c"))
        assertThat(parts.comments).containsExactly("// c")
    }

    @Test
    fun `undoes the strings and the comments that a failed element read`() {
        val parts = lex("x = <p a=\"b\" {/* c */ 1}>d } // e\n")

        assertThat(parts.strings).containsExactly("b")
        assertThat(parts.comments).containsExactly("/* c */", "// e")
    }

    @Test
    fun `does not read an element in a TypeScript file, where a cast looks the same`() {
        val text = "const n = <number>value; f('</number>'); // c\n"

        val parts = lex(text, "cast.test.ts")

        assertThat(parts.code).isEqualTo(blanked(text, "</number>", "// c"))
        assertThat(parts.strings).containsExactly("</number>")
        assertThat(parts.comments).containsExactly("// c")
    }

    @Test
    fun `reads a closing tag of a JSX file whose extension is in upper case`() {
        assertThat(lex("render(<p>it's</p>) // c\n", "View.JSX").comments).containsExactly("// c")
    }
}
