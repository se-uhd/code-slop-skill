package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ImportsTest {
    private fun file(
        language: String,
        text: String
    ) = SourceFile("x", Languages.byId(language)!!, text)

    private fun statements(file: SourceFile): List<String> =
        file.imports.statements
            .sorted()
            .map { file.tokens[it].text }

    @Test
    fun `a Kotlin wildcard import does not bind a name and covers its star`() {
        val file = file("kotlin", "import p.q.*\nimport a.b.C\n\nfun f() = q.R\n")

        assertThat(listOf("q", "C").map { file.imports.binds(it) }).containsExactly(false, true)
        assertThat(file.imports.resolve("q.R")).isEqualTo("q.R")
        assertThat(statements(file))
            .containsExactly("import", "p", ".", "q", ".", "*", "import", "a", ".", "b", ".", "C")
    }

    @Test
    fun `a single Go import binds its alias or the last segment of its path and covers its tokens`() {
        val file = file("go", "package x\n\nimport tt \"testing\"\nimport \"github.com/x/require\"\n\nfunc f() {}\n")

        assertThat(listOf("tt.T", "require.True").map { file.imports.resolve(it) })
            .containsExactly("testing.T", "github.com/x/require.True")
        assertThat(statements(file)).containsExactly("import", "tt", "testing", "import", "github.com/x/require")
    }

    @Test
    fun `a grouped Go import binds the last segment of a path without alias and covers its brackets`() {
        val file = file("go", "import (\n\t\"github.com/stretchr/testify/assert\"\n)\n\nfunc f() {}\n")

        assertThat(file.imports.binds("assert")).isTrue()
        assertThat(file.imports.resolve("assert.Equal")).isEqualTo("github.com/stretchr/testify/assert.Equal")
        assertThat(statements(file)).containsExactly("import", "(", "github.com/stretchr/testify/assert", ")")
    }

    @Test
    fun `a Go import keyword at the end of the text binds nothing`() {
        val file = file("go", "package x\n\nimport")

        assertThat(file.imports.resolve("x.Y")).isEqualTo("x.Y")
    }

    @Test
    fun `a TypeScript default import and a namespace import bind their local names`() {
        val file = file("typescript", "import React from \"react\";\nimport * as fsp from \"fs/promises\";\n")

        assertThat(listOf("React", "fsp.readFile").map { file.imports.resolve(it) })
            .containsExactly("react.default", "fs/promises.readFile")
        assertThat(statements(file))
            .containsExactly("import", "React", "from", "react", "import", "*", "as", "fsp", "from", "fs/promises")
        assertThat(
            listOf("fsp", "React", "readFile").map { file.imports.namespace(it) }
        ).containsExactly(true, false, false)
    }

    @Test
    fun `a TypeScript named import called from binds like any other name`() {
        val file = file("typescript", "import { of, from } from \"rxjs\";\n")

        assertThat(listOf("of", "from").map { file.imports.resolve(it) }).containsExactly("rxjs.of", "rxjs.from")
    }

    @Test
    fun `import meta at the end of a TypeScript file binds nothing`() {
        val file = file("typescript", "import { a } from \"b\";\nconst here = import.meta.dirname\n")

        assertThat(listOf("a", "meta").map { file.imports.binds(it) }).containsExactly(true, false)
    }
}
