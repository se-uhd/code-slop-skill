package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import dev.detekt.api.RuleSetProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.ServiceLoader

class CommentRuleSetProviderTest {
    private val providers = ServiceLoader.load(RuleSetProvider::class.java).toList()

    @Test
    fun `registers the rule set under its own name and under the name of the course repositories`() {
        assertThat(providers.map { it.ruleSetId.value }).containsExactlyInAnyOrder(
            "code-slop-comments",
            "campus-coffee-comments"
        )
    }

    @Test
    fun `gives both names the same rules`() {
        val rules =
            providers.map { provider ->
                provider
                    .instance()
                    .rules.values
                    .map { it(Config.empty).ruleName.value }
            }

        assertThat(rules.distinct()).hasSize(1)
        assertThat(rules.first()).containsExactly(
            "UndocumentedContract",
            "UndocumentedFunctionParameter",
            "KDocLength",
            "LineComment",
            "PrivateKDoc",
            "OpenApiTextLength"
        )
    }
}
