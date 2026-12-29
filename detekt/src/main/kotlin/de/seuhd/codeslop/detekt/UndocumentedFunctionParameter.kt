package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.kdoc.parser.KDocKnownTag
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.isPublic

/**
 * Reports each value parameter of a documented public function that the KDoc neither links, as in `[id]` or
 * `[the user][id]`, nor names in an `@param` tag. An `@property` tag does not count, and neither does a link in a code
 * span or a code block. The rule skips functions without KDoc, local functions, and overrides.
 */
class UndocumentedFunctionParameter(
    config: Config
) : Rule(config, "The KDoc of a public function must link every parameter in its text or name it with @param.") {
    override fun visitNamedFunction(function: KtNamedFunction) {
        if (function.isLocal || function.hasModifier(KtTokens.OVERRIDE_KEYWORD) || !function.isPublic) return
        val kdoc = function.docComment ?: return
        val documented = kdoc.tagSubjects(KDocKnownTag.PARAM) + kdoc.linkedNames()
        function.valueParameters
            .filter { it.name != null && it.name !in documented }
            .forEach { parameter ->
                val name = parameter.nameAsSafeName
                report(
                    Finding(
                        Entity.atName(parameter),
                        "Parameter '$name' of ${function.nameAsSafeName} has no link [$name] and no @param in the KDoc."
                    )
                )
            }
    }
}
