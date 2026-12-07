package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ShardSplitTest {
    private val main =
        ClassIndex(
            listOf(
                CompiledClass("a.Lexer", "a/Lexer.kt", size = 400),
                CompiledClass($$"a.Lexer$Token", "a/Lexer.kt", size = 100),
                CompiledClass("a.Parser", "a/Parser.kt", size = 300),
                CompiledClass("a.Rule", "a/Rule.kt", size = 200),
                CompiledClass("a.Small", "a/Small.kt", size = 100),
                CompiledClass("a.New", "a/New.kt", size = 1000)
            )
        )

    private fun mutant(
        unit: String,
        testsRun: Int,
        status: MutantStatus = MutantStatus.KILLED
    ) = Mutant("a/x.kt", 1, "Negate", status, unit = unit, testsRun = testsRun)

    private val report =
        MutationReport(
            "pit",
            listOf(
                mutant("a.Lexer", 100),
                mutant($$"a.Lexer$Token", 20, MutantStatus.TIMED_OUT),
                mutant("a.Parser", 300),
                mutant("a.Rule", 150),
                mutant("a.Small", 50)
            ),
            emptyList()
        )

    @Test
    fun `reads a shard as its number and the number of shards`() {
        assertThat(Shard.parse("2/3")).isEqualTo(Shard(2, 3))
        assertThat(listOf("0/3", "4/3", "3", "a/b", "1/0", "1/1000").map(Shard::parse)).containsOnlyNulls()
    }

    @Test
    fun `costs a class by the tests of its mutants and a weight for each mutant that timed out`() {
        val split = ShardSplit(main, report)

        assertThat(split.cost("a.Lexer")).isEqualTo(120.0 + ShardSplit.TIMED_OUT_COST)
        assertThat(split.cost("a.Parser")).isEqualTo(300.0)
    }

    @Test
    fun `costs a class without a mutant by its bytes and the cost of a byte of the classes with mutants`() {
        val perByte = (620.0 + ShardSplit.TIMED_OUT_COST) / 1100

        assertThat(ShardSplit(main, report).cost("a.New")).isEqualTo(1000 * perByte)
        assertThat(ShardSplit(main, null).cost("a.Lexer")).isEqualTo(500.0)
        assertThat(ShardSplit(main, MutationReport("pit", emptyList(), emptyList())).cost("a.Rule")).isEqualTo(200.0)
    }

    @Test
    fun `gives each class by falling cost to the shard with the lowest cost, the same for each call`() {
        val split = ShardSplit(main, report)
        val topLevels = setOf("a.Small", "a.Rule", "a.Parser", "a.Lexer")

        val shards = split.split(topLevels, 2)

        assertThat(shards).containsExactly(listOf("a.Lexer", "a.Small"), listOf("a.Parser", "a.Rule"))
        assertThat(split.split(topLevels.reversed().toSet(), 2)).isEqualTo(shards)
        assertThat(split.split(setOf("a.Small"), 3)).containsExactly(listOf("a.Small"), emptyList(), emptyList())
    }

    @Test
    fun `gives a class to the shard with the lower number when two shards cost the same`() {
        val even =
            ShardSplit(main, MutationReport("pit", listOf(mutant("a.Rule", 10), mutant("a.Small", 10)), emptyList()))

        assertThat(even.split(setOf("a.Small", "a.Rule"), 2)).containsExactly(listOf("a.Rule"), listOf("a.Small"))
    }

    @Test
    fun `keeps the nested classes of a shard in their order`() {
        val classes = listOf("a.Lexer", $$"a.Lexer$Token", "a.Parser", "a.Rule", "a.Small")

        val first = ShardSplit(main, report).classesOf(classes, Shard(1, 2))
        val second = ShardSplit(main, report).classesOf(classes, Shard(2, 2))

        assertThat(first).containsExactly("a.Lexer", $$"a.Lexer$Token", "a.Small")
        assertThat(second).containsExactly("a.Parser", "a.Rule")
    }
}
