package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class LanguagesTest {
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
        "src/a.mjs, typescript",
        "src/a.tsx, typescript"
    )
    fun `finds the language of a path by its extension`(
        path: String,
        id: String
    ) {
        assertThat(Languages.of(path)?.id).isEqualTo(id)
    }

    @ParameterizedTest
    @ValueSource(strings = ["Makefile", "src.kt/README", "src/A.java"])
    fun `finds no language for a path without a known extension`(path: String) {
        assertThat(Languages.of(path)).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["kotlin", "swift", "go", "python", "shell", "lua", "applescript", "typescript"])
    fun `finds an adapter by its id`(id: String) {
        assertThat(Languages.byId(id)?.id).isEqualTo(id)
    }

    @Test
    fun `finds no adapter for an unknown id`() {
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
        "spec/a_spec.lua, true",
        "lua/a_test.lua, true",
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
        val language = requireNotNull(Languages.of(path))

        assertThat(language.testPatterns.any { it.containsMatchIn(path) }).isEqualTo(test)
    }
}
