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
    fun `OpenApiTextLength does not report an annotation outside the Swagger annotations`() {
        val code = "import app.Operation\n\n@Operation(summary = ${text(200)})\nfun f() = 1"

        assertEquals(emptyList<String>(), reported(code))
    }

    @Test
    fun `OpenApiTextLength reads an annotation by its qualified name and a text in parentheses`() {
        val code = "@io.swagger.v3.oas.annotations.Operation(summary = (${text(61)}))\nfun f() = 1"

        assertEquals(listOf("io.swagger.v3.oas.annotations.Operation.summary"), reported(code))
    }

    @Test
    fun `OpenApiTextLength counts an escape sequence as one character`() {
        val escaped = "\"" + "\\\"".repeat(60) + "\""
        val code = "import io.swagger.v3.oas.annotations.Operation\n\n@Operation(summary = $escaped)\nfun f() = 1"

        assertEquals(emptyList<String>(), reported(code))
    }

    @Test
    fun `OpenApiTextLength reports the sentences of a summary only, not of a title`() {
        val code =
            "import io.swagger.v3.oas.annotations.OpenAPIDefinition\nimport io.swagger.v3.oas.annotations.Operation\n" +
                "import io.swagger.v3.oas.annotations.info.Info\n\n" +
                "@OpenAPIDefinition(info = Info(title = \"Users. All of them.\"))\nclass Api\n\n" +
                "@Operation(summary = \"Get the users, e.g. all.\", description = \"Get a user. Admins only.\")\n" +
                "fun f() = 1"

        assertEquals(emptyList<String>(), reported(code))
    }

    @Test
    fun `OpenApiTextLength skips a text that is not made of string literals and an argument without a known name`() {
        val long = text(400)
        val code =
            "import io.swagger.v3.oas.annotations.Operation\n\n" +
                "@Operation(summary = SUMMARY)\nfun a() = 1\n\n" +
                "@Operation(summary = $long + SUMMARY)\nfun b() = 1\n\n" +
                "@Operation(summary = SUMMARY + $long)\nfun c() = 1\n\n" +
                "@Operation(summary = $long ?: $long)\nfun d() = 1\n\n" +
                "@Operation($long)\nfun e() = 1\n\n" +
                "@Operation(operationId = $long)\nfun g() = 1"

        assertEquals(emptyList<String>(), reported(code))
    }

    @Test
    fun `OpenApiTextLength does not report a call outside an annotation`() {
        val code = "import io.swagger.v3.oas.annotations.info.Info\n\nval info = Info(title = ${text(200)})"

        assertEquals(emptyList<String>(), reported(code))
    }

    @Test
    fun `OpenApiTextLength reads its limits from the configuration`() {
        val limits = mapOf("maxSummaryLength" to 10, "maxDescriptionLength" to 20, "maxLongDescriptionLength" to 30)
        val strict = OpenApiTextLength(RuleConfig(limits))
        val code =
            "import io.swagger.v3.oas.annotations.Operation\nimport io.swagger.v3.oas.annotations.media.Schema\n\n" +
                "@Operation(summary = ${text(11)}, description = ${text(31)})\n" +
                "fun f(@Schema(description = ${text(21)}) x: Int) = x"

        assertEquals(3, strict.lintSource(code).size)
    }

    @Test
    fun `OpenApiTextLength reports a text in a call nested in another call of an annotation`() {
        val long = text(121)
        val code =
            "import io.swagger.v3.oas.annotations.Operation\nimport io.swagger.v3.oas.annotations.media.Content\n" +
                "import io.swagger.v3.oas.annotations.media.Schema\n" +
                "import io.swagger.v3.oas.annotations.parameters.RequestBody\n\n" +
                "@Operation(requestBody = RequestBody(content = [Content(schema = Schema(description = $long))]))\n" +
                "fun f() = 1"

        assertEquals(listOf("Schema.description"), reported(code))
    }
}
