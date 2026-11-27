package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TlaValueTest {
    @Test
    fun `int, bool, and string read a value of their kind`() {
        assertThat(parseTlaValue(" -12 ").int).isEqualTo(-12L)
        assertThat(parseTlaValue("TRUE").bool).isTrue()
        assertThat(parseTlaValue("FALSE").bool).isFalse()
        assertThat(parseTlaValue(""""two\nlines"""").string).isEqualTo("two\nlines")
    }

    @Test
    fun `items reads the elements of a sequence and of a set, which can be empty`() {
        assertThat(parseTlaValue("<<1, 2>>").items.map { it.int }).containsExactly(1L, 2L)
        assertThat(parseTlaValue("""{"a", "b"}""").items.map { it.string }).containsExactly("a", "b")
        assertThat(parseTlaValue("{ }").items).isEmpty()
        assertThat(parseTlaValue("<<>>").items).isEmpty()
    }

    @Test
    fun `parseTlaValue reads a value that TLC wraps before a separator or a closing bracket`() {
        assertThat(parseTlaValue("<< 1 , 2 >>").items.map { it.int }).containsExactly(1L, 2L)
        assertThat(parseTlaValue("[a |-> 1 , b |-> 2 ]"))
            .isEqualTo(TlaValue.RecordValue(mapOf("a" to TlaValue.IntValue(1), "b" to TlaValue.IntValue(2))))
    }

    @Test
    fun `each accessor fails for a value of another kind`() {
        val record = parseTlaValue("[paid |-> TRUE]")

        assertThatThrownBy { record.int }.isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { record.bool }.isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { record.string }.isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { record.items }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `a view reads the fields of a record and the pairs of a function`() {
        val record = parseTlaValue("[paid |-> TRUE, amount |-> 3]") as TlaValue.RecordValue
        val function = parseTlaValue("(alice :> 2 @@ bob_2 :> 0)") as TlaValue.FunctionValue

        assertThat(record.fields.keys).containsExactly("paid", "amount")
        assertThat(record.fields.getValue("paid").bool).isTrue()
        assertThat(function.pairs.map { (key, value) -> "${(key as TlaValue.NameValue).text}=${value.int}" })
            .containsExactly("alice=2", "bob_2=0")
    }

    @Test
    fun `a word that is no number and no boolean is a model value`() {
        assertThat(parseTlaValue("Alice_1")).isEqualTo(TlaValue.NameValue("Alice_1"))
        assertThat(parseTlaValue("-")).isEqualTo(TlaValue.NameValue("-"))
    }

    @Test
    fun `parseTlaValue keeps the whole text as a name when a value is incomplete or text follows it`() {
        assertThat(parseTlaValue(" <<1, 2 ")).isEqualTo(TlaValue.NameValue("<<1, 2"))
        assertThat(parseTlaValue("[a |-> 1")).isEqualTo(TlaValue.NameValue("[a |-> 1"))
        assertThat(parseTlaValue("[a = 1]")).isEqualTo(TlaValue.NameValue("[a = 1]"))
        assertThat(parseTlaValue("(a :> 1")).isEqualTo(TlaValue.NameValue("(a :> 1"))
        assertThat(parseTlaValue("(a 1)")).isEqualTo(TlaValue.NameValue("(a 1)"))
        assertThat(parseTlaValue("1 2")).isEqualTo(TlaValue.NameValue("1 2"))
        assertThat(parseTlaValue("<<,>>")).isEqualTo(TlaValue.NameValue("<<,>>"))
    }
}
