package de.seuhd.codeslop.detekt

import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

/**
 * Provides the rule set `code-slop-comments`: the Kotlin detectors for the comment rules in `rules/comments` that need
 * the syntax tree of the Kotlin compiler. detekt finds the rule set through `META-INF/services`.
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
