package de.seuhd.codeslop.cli.config

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ConfigTest {
    @TempDir
    lateinit var root: Path

    private val config =
        Config(
            mapOf(
                "name" to "x",
                "count" to 3L,
                "on" to true,
                "list" to listOf("a", 2L),
                "table" to mapOf("key" to "y"),
                "entries" to listOf(mapOf("key" to "one"), "no table", mapOf("key" to "two"))
            ),
            Path.of("code-slop.toml")
        )

    @Test
    fun `reads a value by its dotted path`() {
        assertThat(config.string("table.key")).isEqualTo("y")
        assertThat(config.value("table.missing")).isNull()
        assertThat(config.value("name.key")).isNull()
    }

    @Test
    fun `gives null for a value of another type`() {
        assertThat(config.string("count")).isNull()
        assertThat(config.int("name")).isNull()
        assertThat(config.bool("name")).isNull()
        assertThat(config.strings("table")).isNull()
    }

    @Test
    fun `reads the values of the typed getters`() {
        assertThat(config.int("count")).isEqualTo(3)
        assertThat(config.bool("on")).isTrue()
        assertThat(config.strings("list")).containsExactly("a", "2")
    }

    @Test
    fun `gives a table as a configuration with the same source`() {
        val table = config.table("table")

        assertThat(table.values).isEqualTo(mapOf("key" to "y"))
        assertThat(table.source).isEqualTo(Path.of("code-slop.toml"))
        assertThat(config.table("name").values).isEmpty()
    }

    @Test
    fun `gives the tables of an array of tables and skips its other entries`() {
        val tables = config.tables("entries")

        assertThat(tables.map { it.string("key") }).containsExactly("one", "two")
        assertThat(tables.map { it.source }).containsOnly(Path.of("code-slop.toml"))
        assertThat(config.tables("name")).isEmpty()
    }

    @Test
    fun `gives the defaults for a repository without a configuration file`() {
        val loaded = Config.load(root)

        assertThat(loaded.values).isEmpty()
        assertThat(loaded.source).isNull()
    }

    @Test
    fun `reads the one configuration file, also past a directory of the name of another`() {
        Files.createDirectories(root.resolve("code-slop.toml"))
        Files.writeString(root.resolve(".code-slop.toml"), "name = 'hidden'\n")

        val loaded = Config.load(root)

        assertThat(loaded.values).isEqualTo(mapOf("name" to "hidden"))
        assertThat(loaded.source).isEqualTo(root.toRealPath().resolve(".code-slop.toml"))
    }

    @Test
    fun `refuses a repository with more than one configuration file and names them in the order of lookup`() {
        Files.createDirectories(root.resolve(".claude/code-slop"))
        Files.writeString(root.resolve(".claude/code-slop/code-slop.toml"), "name = 'claude'\n")
        Files.writeString(root.resolve("code-slop.toml"), "name = 'root'\n")

        assertThat(Config.files(root)).containsExactly("code-slop.toml", ".claude/code-slop/code-slop.toml")
        assertThatThrownBy { Config.load(root) }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageContaining("2 configuration files")
            .hasMessageContaining("code-slop.toml and .claude/code-slop/code-slop.toml")
    }
}
