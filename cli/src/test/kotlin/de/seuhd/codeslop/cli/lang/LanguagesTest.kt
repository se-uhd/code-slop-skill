package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.typescript.TypeScriptLanguage
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

class LanguagesTest {
    @TempDir
    lateinit var root: Path

    private object Minimal : LanguageAdapter {
        override val id = "minimal"
        override val extensions = setOf("min")
        override val testPatterns = emptyList<Regex>()
        override val syntax = Syntax.Yaml
    }

    private object Named : LanguageAdapter {
        override val id = "named"
        override val extensions = emptySet<String>()
        override val fileNames = listOf("build/*.min", "Namefile")
        override val syntax = Syntax.Yaml
    }

    @ParameterizedTest
    @CsvSource(
        "scripts/notify.applescript, applescript",
        "tools/count.awk, awk",
        "Dockerfile, dockerfile",
        "lib/filter.jq, jq",
        "plugin/init.lua, lua",
        "etc/newsyslog.d/app.conf, newsyslog",
        "lib/App.pm, perl",
        "tools/clean.sed, sed",
        ".shellcheckrc, shellcheckrc",
        "units/backup.timer, systemd",
        "config/app.toml, toml",
        "Info.plist, xml",
        "config/app.yml, yaml"
    )
    fun `finds a file of each row of the comment languages`(
        path: String,
        id: String
    ) {
        assertThat(Languages.of(path, CommentLanguages.all) { null }?.id).isEqualTo(id)
    }

    @Test
    fun `finds the language of a file by a glob of its name before its extension and its shebang`() {
        val languages = listOf(Minimal, Named)

        assertThat(Languages.of("build/a.min", languages) { error("read the text") }).isEqualTo(Named)
        assertThat(Languages.of("src/build/a.min", languages) { error("read the text") }).isEqualTo(Minimal)
        assertThat(Languages.of("tools/Namefile", languages) { error("read the text") }).isEqualTo(Named)
        assertThat(Minimal.fileNames).isEmpty()
    }

    @Test
    fun `an adapter without its optional names is named by its id and has no example path`() {
        assertThat(Minimal.names).containsExactly("minimal")
        assertThat(Minimal.exampleTestPath).isNull()
    }

    @Test
    fun `an adapter without optional settings declares no interpreters, languages, generated files, or words`() {
        assertThat(Languages.of("bin/run", listOf(Minimal)) { "#!/bin/sh" }).isNull()
        assertThat(listOf(Minimal.interpreters, Minimal.generated, Minimal.reserved, Minimal.alsoRuns))
            .allMatch { it.isEmpty() }
    }

    @Test
    fun `a row of the comment languages is the language of its files and names no files or interpreters by default`() {
        val yaml = CommentLanguages.YAML

        assertThat(Languages.of(".github/workflows/ci.yml") { error("read the text") }).isSameAs(yaml)
        assertThat(listOf(yaml.fileNames, yaml.interpreters, yaml.testPatterns)).allMatch { it.isEmpty() }
    }

    @Test
    fun `a string that is a statement of its own documents the code only in a language with docstrings`() {
        val kotlin = SourceFile("A.kt", KotlinLanguage(), "fun f() {\n    \"text\"\n}\n")
        val python = SourceFile("a.py", Languages.byId("python")!!, "def f():\n    \"text\"\n")

        assertThat(kotlin.documentation).isEmpty()
        assertThat(python.documentation).hasSize(1)
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        "'#!/usr/bin/env -S VAR=1 python3.12 -u', python",
        "'#! /bin/bash -e', shell",
        "'#!/usr/local/bin/lua5.4', lua",
        "'#!/usr/bin/osascript', applescript",
        "'#!/usr/bin/env -S jq -f', jq",
        "'#!/usr/bin/awk -f', awk",
        "'#!/usr/bin/env perl -w', perl",
        "'#!/bin/sed -f', sed"
    )
    fun `finds the language of a script without an extension by the interpreter of its shebang`(
        line: String,
        id: String
    ) {
        assertThat(Languages.of("bin/run") { "$line\necho done\n" }?.id).isEqualTo(id)
    }

    @ParameterizedTest
    @ValueSource(strings = ["#!", "#!/usr/bin/env", "#!/usr/bin/env ruby", "# python3", "python3", "echo\n#!/bin/sh"])
    fun `does not find a language for a shebang of an unknown interpreter or a first line that is no shebang`(
        text: String
    ) {
        assertThat(Languages.of("bin/run") { text }).isNull()
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        "src/Main.kt, kotlin",
        "build.gradle.kts, kotlin",
        "Sources/App/A.SWIFT, swift",
        "pkg/a.go, go",
        "app/a.py, python",
        "test/a.bats, shell",
        "bin/run.sh, shell",
        "lua/a.lua, lua",
        "scripts/a.applescript, applescript",
        "lib/mac-report.jq, jq",
        "scripts/ports.awk, awk",
        "lib/Report.pm, perl",
        "bin/clean.pl, perl",
        "scripts/trim.sed, sed",
        "systemd/mac-update-poll.service, systemd",
        "systemd/seuhd-infra-notify-failure@.service, systemd",
        "systemd/mac-update-poll.timer, systemd",
        "units/backup.mount, systemd",
        "src/a.mjs, typescript",
        "src/a.tsx, typescript",
        "mise.toml, toml",
        ".claude/code-slop/code-slop.toml, toml",
        "config/markdown/limits.yml, yaml",
        ".github/workflows/build.yaml, yaml",
        "mac/de.se-uhd.mac-agent.plist, xml",
        "gradle/verification-metadata.xml, xml",
        "tests/mac.Dockerfile, dockerfile",
        "build/Containerfile, dockerfile",
        "tests/Dockerfile, dockerfile",
        ".shellcheckrc, shellcheckrc",
        "tools/shellcheckrc, shellcheckrc",
        "mac/newsyslog.conf, newsyslog",
        "etc/newsyslog.d/de.se-uhd.mac-agent.conf, newsyslog"
    )
    fun `finds the language of a path by its file name or its extension alone, without its text`(
        path: String,
        id: String
    ) {
        assertThat(Languages.of(path) { error("read the text of $path") }?.id).isEqualTo(id)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "src/A.java", "bin/run.py.orig", ".bashrc", "systemd/a.service.d/override.conf", "package.json",
            "nginx/site.conf", "Dockerfile.md"
        ]
    )
    fun `does not find a language for an unknown extension, whatever the first line of the file`(path: String) {
        assertThat(Languages.of(path) { "#!/bin/sh" }).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["Makefile", "src.kt/README"])
    fun `does not find a language for a file without an extension and without a shebang`(path: String) {
        assertThat(Languages.of(path) { "all: build" }).isNull()
        assertThat(Languages.of(path) { null }).isNull()
    }

    @Test
    fun `reads the first line of a file of a repository only when the file has no extension`() {
        Files.createDirectories(root.resolve("bin/tool"))
        Files.writeString(root.resolve("bin/notify"), "#!/usr/bin/env bash\necho done\n")
        Files.writeString(root.resolve("bin/run.txt"), "#!/usr/bin/env bash\n")
        Files.writeString(root.resolve("bin/Run.SH"), "print('a')\n")

        assertThat(Languages.of(root, "bin/notify")?.id).isEqualTo("shell")
        assertThat(Languages.of(root, "bin/notify", listOf(CommentLanguages.LUA))).isNull()
        assertThat(Languages.of(root, "bin/Run.SH")?.id).isEqualTo("shell")
        assertThat(Languages.of(root, "bin/run.txt")).isNull()
        assertThat(Languages.of(root, "bin/tool")).isNull()
        assertThat(Languages.of(root, "bin/missing")).isNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["kotlin", "swift", "go", "python", "shell", "lua", "applescript", "typescript", "awk", "perl", "sed"]
    )
    fun `finds an adapter by its id`(id: String) {
        assertThat(Languages.byId(id)?.id).isEqualTo(id)
    }

    @Test
    fun `does not find an adapter for an unknown id`() {
        assertThat(Languages.byId("cobol")).isNull()
    }

    @ParameterizedTest(name = "{0} is a test: {1}")
    @CsvSource(
        "src/test/kotlin/A.kt, true",
        "src/main/kotlin/ATest.kt, true",
        "src/main/kotlin/A.kt, false",
        "pkg/a_test.go, true",
        "pkg/a.go, false",
        "tests/test_a.py, true",
        "app/a_test.py, true",
        "app/a.py, false",
        "test/a.bats, true",
        "test/test_a.sh, true",
        "test/a_test.sh, true",
        "bin/a.sh, false",
        "lua/a.lua, false",
        "Tests/AppTests/A.swift, true",
        "Sources/App/ATests.swift, true",
        "Sources/App/A.swift, false",
        "src/a.test.ts, true",
        "src/a.spec.mjs, true",
        "src/__tests__/a.js, true",
        "src/a.ts, false",
        "scripts/a.applescript, false"
    )
    fun `matches the paths of test files by the patterns of their language`(
        path: String,
        test: Boolean
    ) {
        val language = requireNotNull(Languages.of(path) { null })

        assertThat(language.testPatterns.any { it.containsMatchIn(path) }).isEqualTo(test)
    }

    @ParameterizedTest(name = "{0} is generated")
    @CsvSource(
        "vendor/github.com/a/b/b_test.go, b/b_test.go",
        ".build/checkouts/a/Tests/ATests.swift, Tests/ATests.swift"
    )
    fun `skips a test file under a directory that its language declares as generated`(
        generated: String,
        source: String
    ) {
        val files = TestFiles(root, Config.EMPTY)

        assertThat(files.isTest(generated)).isFalse()
        assertThat(files.isTest(source)).isTrue()
    }

    @Test
    fun `reads long brackets as a string only in Lua, so that a nested array elsewhere stays code`() {
        val lua = SourceFile("a.lua", CommentLanguages.LUA, "local s = [[a]]")
        val typescript = SourceFile("a.ts", TypeScriptLanguage(), "const grid = [[1, 2], [3, 4]]")

        assertThat(lua.strings).hasSize(1)
        assertThat(typescript.strings).isEmpty()
    }

    @Test
    fun `gives the delimiters of a block comment, with the level of a long bracket in Lua`() {
        val lua = CommentLanguages.LUA.syntax as Syntax.CLike
        val kotlin = KotlinLanguage().syntax

        assertThat(lua.blockDelimiters("--[==[ a ]==]")).isEqualTo("--[==[" to "]==]")
        assertThat(lua.blockDelimiters("-- a")).isNull()
        assertThat(kotlin.blockDelimiters("/* a */")).isEqualTo("/*" to "*/")
        assertThat(kotlin.blockDelimiters("// a")).isNull()
    }
}
