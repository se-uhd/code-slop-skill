package de.seuhd.codeslop.cli.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class VocabularyTest {
    private val vocabulary =
        Vocabulary(
            listOf("junit5", "JUnit", "mockito", "Kotlin", "AssertJ", "pit", "PIT", "Go", "go test", "go") +
                listOf("node-test", "Node.js", "Node", "Bash", "C#", "GitHub Actions", "testing", "comments", "shell")
        )

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "a JUnit-style test | JUnit",
            "a test of JUnit5 | junit5",
            "a test of JUnit 5 | junit5",
            "AssertJ's assertions | AssertJ",
            "an assert-j assertion | AssertJ",
            "Mockito-Kotlin doubles | mockito",
            "a PIT-based score | pit",
            "kotlinx coroutines | Kotlin",
            "a test in Go | Go",
            "run go test first | go test",
            "a node:test suite | node-test",
            "Node.js scripts | Node.js",
            "a bash script | Bash",
            "a test in C# | C#",
            "a step of GitHub Actions | GitHub Actions"
        ]
    )
    fun `finds a name in its variants`(
        text: String,
        name: String
    ) {
        assertThat(vocabulary.find(text)).contains(name)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "let the request go through",
        "a node of the tree",
        "testing through the public interface",
        "Testing through the public interface",
        "the comments of a test",
        "a shell of a function",
        "a pitfall of the spirit"
    )
    fun `leaves English words alone`(text: String) {
        assertThat(vocabulary.find(text)).isEmpty()
    }
}
