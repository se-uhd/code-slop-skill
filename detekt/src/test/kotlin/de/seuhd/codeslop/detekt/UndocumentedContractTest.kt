package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UndocumentedContractTest {
    private val rule =
        UndocumentedContract(RuleConfig(mapOf("packages" to listOf("ports"), "classSuffixes" to listOf("Properties"))))

    @Test
    fun `UndocumentedContract reports a port and its functions without KDoc`() {
        val code = "package app.ports.api\n\ninterface UserService {\n    fun getAll(): List<String>\n}"

        assertEquals(listOf("UserService", "getAll"), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedContract reports a Properties class without KDoc`() {
        assertEquals(
            listOf("GracePeriodProperties"),
            rule.reportedNames("class GracePeriodProperties(val minutes: Int)")
        )
    }

    @Test
    fun `UndocumentedContract does not report a class outside the ports or a documented port`() {
        val code =
            "package app.ports.api\n\n/** The users. */\ninterface UserService {\n    /** Returns all. */\n" +
                "    fun getAll(): List<String>\n}\n\nclass Helper {\n    fun help() = 1\n}"
        val outside = "package app.domain\n\ninterface Clock {\n    fun now(): Long\n}"

        assertEquals(emptyList<String>(), rule.reportedNames(code))
        assertEquals(emptyList<String>(), rule.reportedNames(outside))
    }

    @Test
    fun `UndocumentedContract skips an override and a documented Properties class`() {
        val code =
            "package app.ports\n\n/** The users. */\ninterface UserService : Base {\n    override fun base()\n}\n\n" +
                "/** A port without functions. */\ninterface Empty\n\n" +
                "/** The limits. */\nclass LimitProperties(val max: Int)"

        assertEquals(emptyList<String>(), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedContract finds a port only in a package named ports`() {
        val code = "package app.myports.api\n\ninterface UserService {\n    fun getAll(): List<String>\n}"

        assertEquals(emptyList<String>(), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedContract reports a nested Properties class without KDoc`() {
        val code = "/** The configuration. */\nclass Settings {\n    class LimitProperties(val max: Int)\n}"

        assertEquals(listOf("LimitProperties"), rule.reportedNames(code))
    }

    @Test
    fun `UndocumentedContract reports each public interface and each class of ConfigurationProperties by default`() {
        val defaults = UndocumentedContract(Config.empty)
        val code =
            "package app.api\n\ninterface Clock {\n    fun now(): Long\n}\n\ninternal interface Cache\n\n" +
                "private interface Hidden\n\n@ConfigurationProperties(\"app\")\n" +
                "class AppSettings(val name: String)\n\nclass GracePeriodProperties(val minutes: Int)"

        assertEquals(listOf("Clock", "now", "AppSettings"), defaults.reportedNames(code))
    }

    @Test
    fun `UndocumentedContract takes the packages, the suffixes, and the annotations of a contract from its settings`() {
        val configured =
            UndocumentedContract(
                RuleConfig(
                    mapOf(
                        "packages" to listOf("spi"),
                        "classSuffixes" to listOf("Settings"),
                        "classAnnotations" to listOf("Bound")
                    )
                )
            )
        val code =
            "package app.spi\n\ninterface Plugin\n\nclass AppSettings\n\n@Bound\nclass Limits\n\n" +
                "@ConfigurationProperties\nclass Other"
        val outside = "package app.ports\n\ninterface UserPort"

        assertEquals(listOf("Plugin", "AppSettings", "Limits"), configured.reportedNames(code))
        assertEquals(emptyList<String>(), configured.reportedNames(outside))
    }
}
