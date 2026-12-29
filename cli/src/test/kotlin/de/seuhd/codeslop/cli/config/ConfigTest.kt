package de.seuhd.codeslop.cli.config

import de.seuhd.codeslop.cli.support.valuesIn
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
                "list" to listOf("a", "b"),
                "table" to mapOf("key" to "y", "inner" to mapOf("count" to "3"), "list" to listOf("a", 2L)),
                "entries" to listOf(mapOf("key" to "one"), mapOf("key" to "two")),
                "mixed" to listOf(mapOf("key" to "one"), "no table")
            ),
            Path.of("code-slop.toml")
        )

    private fun refused(read: () -> Unit) = assertThatThrownBy { read() }.isInstanceOf(ConfigException::class.java)

    @Test
    fun `reads a value by its dotted path`() {
        assertThat(config.string("table.key")).isEqualTo("y")
        assertThat(config.value("table.missing")).isNull()
        assertThat(config.value("missing.key")).isNull()
    }

    @Test
    fun `reads the values of the typed getters`() {
        assertThat(config.int("count")).isEqualTo(3)
        assertThat(config.bool("on")).isTrue()
        assertThat(config.strings("list")).containsExactly("a", "b")
        assertThat(config.int("missing")).isNull()
    }

    @Test
    fun `refuses a value of another type and names its key with its table`() {
        val table = config.table("table")

        refused { config.string("count") }.hasMessageStartingWith("count ")
        refused { config.int("name") }.hasMessageStartingWith("name ")
        refused { config.bool("count") }.hasMessageStartingWith("count ")
        refused { config.strings("table") }.hasMessageStartingWith("table ")
        refused { table.strings("list") }.hasMessageStartingWith("[table] list ")
        refused { table.int("inner.count") }.hasMessageStartingWith("[table.inner] count ")
        refused { config.value("name.key") }.hasMessageStartingWith("name ")
    }

    @Test
    fun `refuses a date for a key of each type and names its key and the date`() {
        val dated = Config(Toml.parse("[table]\nday = 1979-05-27\nlist = [1979-05-27]\n"))

        refused { dated.string("table.day") }.hasMessageStartingWith("[table] day ").hasMessageContaining("1979-05-27")
        refused { dated.int("table.day") }.hasMessageStartingWith("[table] day ")
        refused { dated.bool("table.day") }.hasMessageStartingWith("[table] day ")
        refused { dated.table("table.day") }.hasMessageStartingWith("[table] day ")
        refused { dated.tables("table.day") }.hasMessageStartingWith("[table] day ")
        refused { dated.strings("table.day") }.hasMessageStartingWith("[table] day ")
        refused { dated.strings("table.list") }.hasMessageStartingWith("[table] list ")
        refused { dated.value("table.day.key") }.hasMessageStartingWith("[table] day ")
    }

    @Test
    fun `gives a table as a configuration with the same source, and refuses a value that is no table`() {
        val table = config.table("table")

        assertThat(table.values.keys).containsExactly("key", "inner", "list")
        assertThat(table.source).isEqualTo(Path.of("code-slop.toml"))
        assertThat(config.table("missing").values).isEmpty()
        refused { config.table("name") }.hasMessageStartingWith("name ")
    }

    @Test
    fun `gives the tables of an array of tables, and refuses an entry that is no table`() {
        val tables = config.tables("entries")

        assertThat(tables.map { it.string("key") }).containsExactly("one", "two")
        assertThat(tables.map { it.source }).containsOnly(Path.of("code-slop.toml"))
        refused { config.tables("mixed") }.hasMessageStartingWith("mixed ")
        refused { config.tables("name") }.hasMessageStartingWith("name ")
    }

    @Test
    fun `refuses a value that is no array where an array of strings or tables belongs, and names its key`() {
        refused { config.tables("name", plain = "path") }
            .hasMessageStartingWith("name ")
            .hasMessageContainingAll("strings", "tables")
    }

    @Test
    fun `reads a value of another type as absent when lenient, also in its tables`() {
        val lenient = config.lenient()

        assertThat(lenient.string("count")).isNull()
        assertThat(lenient.value("name.key")).isNull()
        assertThat(lenient.table("name").values).isEmpty()
        assertThat(lenient.table("table").strings("list")).containsExactly("a", "2")
        assertThat(lenient.table("table").int("inner.count")).isNull()
        assertThat(lenient.tables("mixed").map { it.string("key") }).containsExactly("one")
        assertThat(lenient.tables("mixed").single().int("key")).isNull()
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
        Files.writeString(root.resolve(".code-slop.toml"), "[tests]\nbaseline = 'hidden.csv'\n")

        val loaded = Config.load(root)

        assertThat(loaded.values).isEqualTo(mapOf("tests" to mapOf("baseline" to "hidden.csv")))
        assertThat(loaded.source).isEqualTo(root.toRealPath().resolve(".code-slop.toml"))
    }

    @Test
    fun `refuses a repository with more than one configuration file and names them in the order of lookup`() {
        Files.createDirectories(root.resolve("config"))
        Files.writeString(root.resolve("config/code-slop.toml"), "name = 'config'\n")
        Files.writeString(root.resolve("code-slop.toml"), "name = 'root'\n")

        assertThat(Config.files(root)).containsExactly("code-slop.toml", "config/code-slop.toml")
        assertThatThrownBy { Config.load(root) }.isInstanceOfSatisfying(ConfigException::class.java) { refused ->
            assertThat(refused.kind).isEqualTo("several-configuration-files")
            assertThat(valuesIn(refused.message, "2", "code-slop.toml", ".code-slop.toml", "config/code-slop.toml"))
                .containsExactly("2", "code-slop.toml", "config/code-slop.toml")
        }
    }

    @Test
    fun `refuses a configuration file with a key that no reader takes, also one of an earlier release`() {
        Files.writeString(
            root.resolve("code-slop.toml"),
            "[exemptions]\nafter = ['ADR-\\d{3} ']\n[tests.searches]\ncalls = [\"verify_output\"]\n"
        )

        assertThatThrownBy { Config.load(root) }.isInstanceOfSatisfying(ConfigException::class.java) { refused ->
            assertThat(refused.kind).isEqualTo("unknown-setting")
            assertThat(valuesIn(refused.message, "code-slop.toml", "exemptions", "[tests]", "searches"))
                .containsExactly("code-slop.toml", "exemptions", "code-slop.toml", "[tests]", "searches")
        }
    }
}
