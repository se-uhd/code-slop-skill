package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ChainsTest {
    private fun file(
        language: String,
        text: String
    ) = SourceFile("x", Languages.byId(language)!!, text)

    private fun calls(
        language: String,
        text: String
    ) = file(language, text).calls.map { it.name }

    @Test
    fun `follows a chain over not-null assertions, safe calls, and an index`() {
        val kotlin =
            calls("kotlin", "val n = user!!.name.trim()\nval port = args[0].toInt()\nval m = user?.mail?.trim()")
        val typescript = calls("typescript", "const n = user!.name.trim()")

        assertThat(kotlin).containsExactly("user.name.trim", "args.toInt", "user.mail.trim")
        assertThat(typescript).containsExactly("user.name.trim")
    }

    @Test
    fun `reads a member in brackets with a string and an optional call as links in TypeScript`() {
        val typescript =
            calls("typescript", "test[\"only\"](\"t\", f)\npage?.waitForTimeout?.(1)\nx[\"a-b\"](1)\ny[k](2)")
        val kotlin = calls("kotlin", "val v = map[\"only\"](1)")

        assertThat(typescript).containsExactly("test.only", "page.waitForTimeout")
        assertThat(kotlin).isEmpty()
    }

    @Test
    fun `continues a call on the next line in TypeScript, but not in Kotlin`() {
        val typescript = calls("typescript", "expect\n  (x).toBe(x)")
        val kotlin = calls("kotlin", "val f = g\n(x).toString()")

        assertThat(typescript).containsExactly("expect", "expect.toBe")
        assertThat(kotlin).isEmpty()
    }

    @Test
    fun `follows a chain past a member in brackets`() {
        val calls = calls("typescript", "test[\"skip\"].each([1])(\"t\", f)")

        assertThat(calls).containsExactly("test.skip.each")
    }

    @Test
    fun `follows a chain over the trailing lambdas of its calls`() {
        val calls = calls("kotlin", "val xs = listOf(1).map { it * 2 }.filter { it > 2 }")

        assertThat(calls).containsExactly("listOf", "listOf.map", "listOf.map.filter")
    }

    @Test
    fun `follows a chain over a trailing lambda with a label on the line of its call`() {
        val calls = calls("kotlin", "xs.map each@{ it * 2 }.filter { it > 2 }\nval ys = zs\nother@{ run() }")

        assertThat(calls).containsExactly("xs.map", "xs.map.filter", "run")
        assertThat(calls("kotlin", "xs.fold(0) sum@{ a, b -> a + b }.coerceAtLeast(3)"))
            .containsExactly("xs.fold", "xs.fold.coerceAtLeast")
        assertThat(calls("kotlin", "if (open) pay() else run { close() }.also { log() }"))
            .containsExactly("pay", "run", "run.also", "close", "log")
    }

    @Test
    fun `ends a chain after the type arguments of a class reference`() {
        val text = "val type = Box<Int>::class"
        val tokens = file("kotlin", text).tokens

        val chain = requireNotNull(Chain.at(tokens, tokens.indexAt(text.indexOf("Box"))))

        assertThat(tokens.render(chain.start..chain.end)).isEqualTo("Box < Int >")
        assertThat(chain.links.map { link -> link.typeArguments?.let(tokens::render) }).containsExactly("Int")
    }

    @Test
    fun `reads the type arguments of a call`() {
        val file = file("kotlin", "val names = emptyList<String>()")

        val call = file.calls.single()

        assertThat(call.name).isEqualTo("emptyList")
        assertThat(call.link.typeArguments?.let(file.tokens::render)).isEqualTo("String")
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["string | null", "-1 | 1", "string[]", "'a'", "{ id: number }", "(a: string) => void", "Map<K, V>"]
    )
    fun `reads each type between the type arguments of a call`(type: String) {
        val call = file("typescript", "expect<$type>(s).toBe(s)").calls.last()

        assertThat(call.name).isEqualTo("expect.toBe")
        assertThat(call.chain.arguments(call.chain.links.first())).hasSize(1)
    }

    @Test
    fun `reads a file that starts or ends with type arguments`() {
        val start = calls("typescript", "<string>name.trim()")
        val end = calls("kotlin", "val names = read()\ntypealias Names = List<String>")

        assertThat(start).containsExactly("name.trim")
        assertThat(end).containsExactly("read")
    }

    @Test
    fun `ends a chain at a line break before a bracket`() {
        val tokens = file("kotlin", "assertThat(x)\n(w)").tokens

        val chain = requireNotNull(Chain.at(tokens, 0))

        assertThat(tokens.render(chain.start..chain.end)).isEqualTo("assertThat ( x )")
    }

    @Test
    fun `does not take a declared name for a call, such as a function or a Go method`() {
        val kotlin = calls("kotlin", "fun start() {\n    run()\n}")
        val go = calls("go", "func (s *Server) Start() error {\n\treturn s.listen()\n}")

        assertThat(kotlin).containsExactly("run")
        assertThat(go).contains("s.listen").doesNotContain("Start")
    }

    @Test
    fun `reads a call on the line after a value with the name of a keyword`() {
        val members = "val a = cart.type\nrun()\nval b = cart?.type\nstop()\nval c = Cart::type\nwait()\n"

        assertThat(calls("kotlin", members)).containsExactly("run", "stop", "wait")
        assertThat(calls("kotlin", "val kind = type\nrun()\n")).containsExactly("run")
        assertThat(calls("typescript", "const kind = type\nrun()\n")).containsExactly("run")
        assertThat(calls("kotlin", "cart.type shouldBe(a)\ncart?.type shouldBe(b)\nCart::type shouldBe(c)\n"))
            .containsExactly("shouldBe", "shouldBe", "shouldBe")
    }

    @Test
    fun `does not take a generic function for a call, and keeps a call after a comparison`() {
        val generic = calls("kotlin", "private fun <T> first(items: List<T>): T = items.first()\n")
        val nested = calls("kotlin", "fun <T : Comparable<T>> largest(a: T, b: T) = maxOf(a, b)\n")
        val compared = calls("kotlin", "val big = a < b && c > limit()\nval shifted = x >> size()\n")

        assertThat(generic).containsExactly("items.first")
        assertThat(nested).containsExactly("maxOf")
        assertThat(compared).containsExactly("limit", "size")
    }

    @Test
    fun `reads a call through this or super with the word in its name, which no import binds`() {
        val text =
            "import { notify } from \"./host\";\nexport class Runtime extends Base {\n  connect(): void {\n" +
                "    this.host.notify(\"x\", \"info\");\n    super.connect();\n    this.stop();\n  }\n}\n"
        val calls = file("typescript", text).calls.filter { it.line > 3 }

        assertThat(calls.map { it.name }).containsExactly("this.host.notify", "super.connect", "this.stop")
        assertThat(calls.map { it.simpleName }).containsExactly("notify", "connect", "stop")
        assertThat(calls.first().arguments).hasSize(2)
    }

    @Test
    fun `takes this and super of a constructor for no call, but the calls after them`() {
        val kotlin =
            calls(
                "kotlin",
                "class A(val x: Int) : B() {\n    constructor() : this(0)\n    constructor(s: String) : super(s)\n" +
                    "    fun f() = this.apply { run() }\n}\n"
            )
        val typescript = calls("typescript", "class E extends Error {\n  constructor() {\n    super(\"x\");\n  }\n}\n")
        val python = calls("python", "class E(Exception):\n    def __init__(self):\n        super().__init__(\"x\")\n")

        assertThat(kotlin).contains("this.apply", "run").doesNotContain("this", "super")
        assertThat(typescript).doesNotContain("super")
        assertThat(python).containsExactly("super.__init__")
    }

    @Test
    fun `reads a comparison as no type arguments, also at the end of a file`() {
        val comparison = calls("kotlin", "if (retries < max && elapsed > (timeout * 2)) fail()")
        val unformatted = calls("kotlin", "if (retries<max && elapsed>(timeout * 2)) fail()")
        val either = calls("kotlin", "if (retries<max || elapsed>(timeout * 2)) fail()")
        val statements = calls("kotlin", "val few = retries<max; val late = elapsed>(timeout * 2)")
        val last = calls("kotlin", "val ok = count < limit")

        assertThat(comparison).containsExactly("fail")
        assertThat(unformatted).containsExactly("fail")
        assertThat(either).containsExactly("fail")
        assertThat(statements).isEmpty()
        assertThat(last).isEmpty()
    }
}
