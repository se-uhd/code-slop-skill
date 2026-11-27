package de.seuhd.codeslop.detekt

import dev.detekt.api.Config
import org.jetbrains.kotlin.psi.KtCallElement
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OpenApiTextLengthTest {
    private val rule = OpenApiTextLength(Config.empty)

    private fun text(length: Int) = "\"" + "a".repeat(length - 1) + ".\""

    private fun reported(code: String): List<String> =
        rule.lintSource(code).map {
            val argument = it.entity.ktElement as KtValueArgument
            val annotation = argument.getStrictParentOfType<KtCallElement>()?.calleeExpression?.text
            "$annotation.${argument.getArgumentName()?.asName}"
        }

    private fun controller(
        summary: Int,
        description: Int,
        longDescription: Int
    ) = """
        import io.swagger.v3.oas.annotations.OpenAPIDefinition
        import io.swagger.v3.oas.annotations.Operation
        import io.swagger.v3.oas.annotations.info.Info
        import io.swagger.v3.oas.annotations.media.Schema
        import io.swagger.v3.oas.annotations.parameters.RequestBody as ApiRequestBody

        @OpenAPIDefinition(info = Info(title = ${text(summary)}, description = ${text(longDescription)}))
        class Dto(@field:Schema(description = "a" + ${text(description - 1)}) val x: Int)

        class Controller {
            @Operation(summary = ${text(summary)}, description = ${text(longDescription)})
            fun f(@ApiRequestBody(description = ${text(description)}) dto: Dto) = dto
        }
        """.trimIndent()

    @Test
    fun `OpenApiTextLength accepts a title and summary of 60 characters and descriptions of 120 and 360 characters`() {
        assertEquals(
            emptyList<String>(),
            reported(controller(summary = 60, description = 120, longDescription = 360))
        )
    }

    @Test
    fun `OpenApiTextLength reports a title and summary of 61 characters and descriptions of 121 and 361 characters`() {
        assertEquals(
            listOf(
                "Info.title",
                "Info.description",
                "Schema.description",
                "Operation.summary",
                "Operation.description",
                "ApiRequestBody.description"
            ),
            reported(controller(summary = 61, description = 121, longDescription = 361))
        )
    }

    @Test
    fun `OpenApiTextLength reports a summary with two sentences`() {
        val code =
            "import io.swagger.v3.oas.annotations.Operation\n\n" +
                "@Operation(summary = \"Get a user. Admins only.\")\nfun f() = 1"

        assertEquals(listOf("Operation.summary"), reported(code))
    }

    @Test
    fun `OpenApiTextLength reports no annotation outside the Swagger annotations`() {
        val code = "import app.Operation\n\n@Operation(summary = ${text(200)})\nfun f() = 1"

        assertEquals(emptyList<String>(), reported(code))
    }
}
