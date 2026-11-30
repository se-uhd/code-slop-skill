package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.RuleSetProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.ServiceLoader

class CommentRuleSetProviderTest {
    private val providers = ServiceLoader.load(RuleSetProvider::class.java).toList()

    @Test
    fun `registers the rule set under its own name only`() {
        assertThat(providers.map { it.ruleSetId.value }).containsExactly("code-slop-comments")
    }

    @Test
    fun `gives the rule set its rules in the order of their configuration`() {
        val rules =
            providers
                .single()
                .instance()
                .rules.values
                .map { it(Config.empty).ruleName.value }

        assertThat(rules).containsExactly(
            "UndocumentedContract",
            "UndocumentedFunctionParameter",
            "KDocLength",
            "LineComment",
            "PrivateKDoc",
            "OpenApiTextLength"
        )
    }
}
