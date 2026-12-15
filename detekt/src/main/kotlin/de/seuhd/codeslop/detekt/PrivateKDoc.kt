package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtNamedDeclaration

/**
 * Reports a KDoc on a private declaration, such as a class, an object, a function, or a property, because KDoc belongs
 * only on a contract (rule `no-private-doc-comment`). With `internal: true`, it also reports a KDoc on an internal
 * declaration. detekt's `DocumentationOverPrivateFunction` and `DocumentationOverPrivateProperty` do not cover private
 * classes and objects.
 */
class PrivateKDoc(
    config: Config
) : Rule(config, "A private declaration must not have KDoc.") {
    private val internal: Boolean by config(false)

    override fun visitNamedDeclaration(declaration: KtNamedDeclaration) {
        super.visitNamedDeclaration(declaration)
        val visibility =
            when {
                declaration.hasModifier(KtTokens.PRIVATE_KEYWORD) -> "private"
                internal && declaration.hasModifier(KtTokens.INTERNAL_KEYWORD) -> "internal"
                else -> null
            }
        if (declaration.docComment != null && visibility != null) {
            report(
                Finding(Entity.atName(declaration), "The $visibility ${declaration.nameAsSafeName} has KDoc. $ADVICE")
            )
        }
    }

    private companion object {
        const val ADVICE = "Delete the KDoc. Move a reason into an ADR, and point to it with '// ADR-NNN <text>'."
    }
}
