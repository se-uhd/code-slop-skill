package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GoBuildTest {
    private fun file(header: String): SourceFile =
        SourceFile("x_test.go", Languages.byId("go")!!, "$header\n\npackage x\n\nvar s = `\n//go:build e2e\n`\n")

    private fun config(tags: List<String>) = Config(mapOf("tests" to mapOf("go" to mapOf("exempt-build-tags" to tags))))

    private fun exempt(
        header: String,
        tags: List<String> = listOf("e2e", "ignore", "smoke")
    ): Boolean = GoBuild.exempt(file(header), config(tags))

    @Test
    fun `exempts a file that no plain run of go test and some run with the named tags builds`() {
        val results =
            listOf(
                "//go:build e2e",
                "//go:build ignore",
                "//go:build probe || smoke",
                "//go:build linux && e2e",
                "//go:build (e2e || latex) && !windows",
                "//go:build e2e && !smoke"
            ).map { exempt(it) }

        assertThat(results).containsOnly(true)
    }

    @Test
    fun `keeps a file that no run with the named tags builds, and each file without a named tag`() {
        val other =
            listOf(
                "//go:build e2e",
                "//go:build probe && e2e",
                "//go:build !probe && smoke",
                "//go:build !linux && !darwin && linux"
            )

        assertThat(other.map { exempt(it, listOf("probe")) }).containsOnly(false)
        assertThat(exempt("//go:build probe", emptyList())).isFalse()
        assertThat(GoBuild.exempt(file("//go:build probe"), Config.EMPTY)).isFalse()
    }

    @Test
    fun `keeps a file that some plain run of go test builds`() {
        val results =
            listOf(
                "//go:build !integration",
                "//go:build linux",
                "//go:build go1.22",
                "//go:build unix || e2e",
                "//go:build !e2e || smoke",
                "//go:build cgo && amd64",
                "//go:build goexperiment.rangefunc",
                "",
                "// A comment that is no constraint."
            ).map { exempt(it) }

        assertThat(results).containsOnly(false)
    }

    @Test
    fun `keeps a file whose constraint does not parse`() {
        val results =
            listOf(
                "//go:build (e2e",
                "//go:build e2e &&",
                "//go:build e2e ||| x",
                "//go:build e2e)"
            ).map { exempt(it) }

        assertThat(results).containsOnly(false)
    }

    @Test
    fun `reads the old plus build lines, where a space is or, a comma is and, and the lines are and`() {
        val results =
            listOf(
                "// +build e2e",
                "// +build linux,e2e",
                "// +build e2e smoke",
                "// +build linux darwin\n// +build e2e",
                "// +build !e2e",
                "// +build linux e2e",
                "// +build e2e*"
            ).map { exempt(it) }

        assertThat(results).containsExactly(true, true, true, true, false, false, false)
    }

    @Test
    fun `prefers the go build line to the plus build lines`() {
        assertThat(exempt("//go:build !e2e\n// +build e2e")).isFalse()
        assertThat(exempt("// +build !e2e\n//go:build e2e")).isTrue()
    }

    @Test
    fun `reads only the comments before the package clause, and needs one`() {
        val late = SourceFile("x_test.go", Languages.byId("go")!!, "package x\n\n//go:build e2e\n")
        val none = SourceFile("x_test.go", Languages.byId("go")!!, "//go:build e2e\n\nfunc TestX(t *testing.T) {}\n")
        val block = SourceFile("x_test.go", Languages.byId("go")!!, "/*\n//go:build e2e\n*/\npackage x\n")

        assertThat(listOf(late, none, block).map { GoBuild.exempt(it, config(listOf("e2e"))) }).containsOnly(false)
    }

    @Test
    fun `ands two go build lines and parses tab, not, and parentheses`() {
        val expression = GoBuild.constraint(file("//go:build\t!(a||b)\n//go:build c"))

        assertThat(expression).isEqualTo(
            GoBuild.Expression.And(
                GoBuild.Expression.Not(GoBuild.Expression.Or(GoBuild.Expression.Tag("a"), GoBuild.Expression.Tag("b"))),
                GoBuild.Expression.Tag("c")
            )
        )
    }

    @Test
    fun `decides a constraint with many release tags by its cases`() {
        val never = (listOf("e2e") + (1..13).map { "go1.$it" }).joinToString(" && ")
        val some = (1..13).joinToString(" && ") { "go1.$it" }

        assertThat(exempt("//go:build $never")).isTrue()
        assertThat(exempt("//go:build $some")).isFalse()
    }
}
