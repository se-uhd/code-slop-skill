package de.seuhd.codeslop.detekt

import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

/**
 * Provides the rule set `code-slop-comments`, which detekt finds through `META-INF/services`: the detectors of the
 * comment rules of `rules/comments` for the Kotlin profile, which need the syntax tree of the Kotlin compiler.
 */
class CommentRuleSetProvider : RuleSetProvider {
    override val ruleSetId = RuleSetId("code-slop-comments")

    override fun instance(): RuleSet =
        RuleSet(
            ruleSetId,
            listOf(
                ::UndocumentedContract,
                ::UndocumentedFunctionParameter,
                ::KDocLength,
                ::LineComment,
                ::PrivateKDoc,
                ::OpenApiTextLength
            )
        )
}
