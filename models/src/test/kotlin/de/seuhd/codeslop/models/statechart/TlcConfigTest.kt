package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TlcConfigTest {
    @Test
    fun `parse collects the names after each INVARIANT and INVARIANTS up to the next keyword`() {
        val config = TlcConfig.parse("INVARIANT TypeOk\nINIT Init\nINVARIANTS Small INVARIANTLike\nNEXT Next\n")

        assertThat(config.invariants).containsExactly("TypeOk", "Small", "INVARIANTLike")
        assertThat(config.withInvariants(emptyList())).isEqualTo("INIT Init NEXT Next\n")
    }

    @Test
    fun `withInvariants keeps every token other than an invariant and lists the kept invariants last`() {
        val config = TlcConfig.parse("CONSTANTS\n  Users = {a, b}\nINVARIANT A B\nSPECIFICATION Spec \\* comment\n")

        assertThat(config.withInvariants(listOf("A", "B")))
            .isEqualTo("CONSTANTS Users = {a, b} SPECIFICATION Spec\nINVARIANTS A B\n")
    }

    @Test
    fun `the check for deadlocks is on unless CHECK_DEADLOCK FALSE turns it off`() {
        assertThat(TlcConfig.parse("SPECIFICATION Spec\n").checksDeadlock).isTrue()
        assertThat(TlcConfig.parse("CHECK_DEADLOCK TRUE\nSPECIFICATION Spec\n").checksDeadlock).isTrue()
        assertThat(TlcConfig.parse("SPECIFICATION Spec\nCHECK_DEADLOCK").checksDeadlock).isTrue()
        assertThat(TlcConfig.parse("CHECK_DEADLOCK FALSE\nSPECIFICATION Spec\n").checksDeadlock).isFalse()
    }

    @Test
    fun `parse refuses a constraint and a temporal property and names each`() {
        assertThatThrownBy { TlcConfig.parse("SPECIFICATION Spec\nCONSTRAINT Bound\nPROPERTY Live\nCONSTRAINT B2") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("CONSTRAINT, PROPERTY ")
    }
}
