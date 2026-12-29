package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.test.utils.compileContentForTest
import dev.detekt.test.utils.compileForTest
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.writeText
import kotlin.reflect.KClass

internal fun Rule.lintSource(code: String): List<Finding> =
    visitFile(compileContentForTest(code), LanguageVersionSettingsImpl.DEFAULT)

internal fun Rule.reportedNames(code: String): List<String?> =
    lintSource(code).map { (it.entity.ktElement as KtNamedDeclaration).name }

internal fun Rule.lintSourceIn(
    repository: Path,
    code: String,
    vararg adrs: String,
    folder: String = "doc/adr"
): List<Finding> {
    val decisions = repository.resolve(folder).createDirectories()
    adrs.forEach { decisions.resolve("$it-a-decision.md").createFile() }
    val source = repository.resolve("src").createDirectories().resolve("Test.kt")
    source.writeText(code)
    return visitFile(compileForTest(source), LanguageVersionSettingsImpl.DEFAULT)
}

internal class RuleConfig(
    private val values: Map<String, Any>
) : Config {
    override val parent: Config? = null

    override fun subConfig(key: String): Config = RuleConfig(emptyMap())

    override fun subConfigKeys(): Set<String> = emptySet()

    override fun <T : Any> valueOrNull(
        key: String,
        type: KClass<T>
    ): T? = values[key]?.let(type.javaObjectType::cast)
}
