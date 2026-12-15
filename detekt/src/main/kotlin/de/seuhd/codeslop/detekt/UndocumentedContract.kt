package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass

/**
 * Reports a contract without KDoc: an interface that other modules can implement, each function that it declares, and a
 * class that binds configuration properties (rule `contract-has-doc-comment`). An interface counts unless it is private
 * or internal, and, if `packages` is set, only in a package with one of these segments, such as `ports`. A class counts
 * if it has an annotation in `classAnnotations`, by default `ConfigurationProperties`, or a name that ends with a
 * suffix in `classSuffixes`.
 */
class UndocumentedContract(
    config: Config
) : Rule(config, "Contracts, their functions, and classes that bind configuration properties must have KDoc.") {
    private val packages: List<String> by config(emptyList())
    private val classSuffixes: List<String> by config(emptyList())
    private val classAnnotations: List<String> by config(listOf("ConfigurationProperties"))

    override fun visitClass(klass: KtClass) {
        val contract = klass.isInterface() && visible(klass) && inPackages(klass)
        if ((contract || binds(klass)) && klass.docComment == null) {
            report(Finding(Entity.atName(klass), "The contract ${klass.nameAsSafeName} is missing KDoc."))
        }
        if (contract) {
            klass.body
                ?.functions
                ?.filter { it.docComment == null && !it.hasModifier(KtTokens.OVERRIDE_KEYWORD) }
                ?.forEach {
                    report(
                        Finding(
                            Entity.atName(it),
                            "The function ${it.nameAsSafeName} of the contract ${klass.nameAsSafeName} is missing KDoc."
                        )
                    )
                }
        }
        super.visitClass(klass)
    }

    private fun visible(klass: KtClass): Boolean =
        !klass.hasModifier(KtTokens.PRIVATE_KEYWORD) && !klass.hasModifier(KtTokens.INTERNAL_KEYWORD)

    private fun inPackages(klass: KtClass): Boolean =
        packages.isEmpty() ||
            klass.containingKtFile.packageFqName
                .pathSegments()
                .any { it.asString() in packages }

    private fun binds(klass: KtClass): Boolean {
        val name = klass.name.orEmpty()
        val annotations = classAnnotations.map { it.substringAfterLast('.') }
        return classSuffixes.any(name::endsWith) ||
            klass.annotationEntries.any { it.shortName?.asString() in annotations }
    }
}
