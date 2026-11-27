package de.seuhd.codeslop.detekt

import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

/**
 * Provides the rule set `code-slop-comments` with the detectors of the comment rules of `rules/comments` for the Kotlin
 * profile, which need the syntax tree of the Kotlin compiler. detekt finds the rule set through `META-INF/services`.
 */
class CommentRuleSetProvider : RuleSetProvider {
    override val ruleSetId = RuleSetId("code-slop-comments")

    override fun instance(): RuleSet = RuleSet(ruleSetId, RULES)

    companion object {
        /** The rules of the rule set, in the order of their configuration. */
        val RULES =
            listOf(
                ::UndocumentedContract,
                ::UndocumentedFunctionParameter,
                ::KDocLength,
                ::LineComment,
                ::PrivateKDoc,
                ::OpenApiTextLength
            )
    }
}

/**
 * Provides the same rules under the name `campus-coffee-comments`, which the `detekt.yml` of coffee-kitty and
 * campus-coffee-consumption names, so that their configuration and the findings that students see stay as they were.
 * Each rule is active only where a configuration activates it, so a repository names one of the two rule sets in its
 * configuration, and no rule runs twice.
 */
class CampusCoffeeCommentRuleSetProvider : RuleSetProvider {
    override val ruleSetId = RuleSetId("campus-coffee-comments")

    override fun instance(): RuleSet = RuleSet(ruleSetId, CommentRuleSetProvider.RULES)
}
