package de.seuhd.codeslop.cli.json

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonFactoryBuilder
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.PrettyPrinter
import com.fasterxml.jackson.core.SerializableString
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.io.CharacterEscapes
import com.fasterxml.jackson.core.json.JsonWriteFeature
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.core.util.Separators
import java.io.StringWriter

/**
 * Reads and writes JSON (RFC 8259) with Jackson (ADR 033). An object is a [Map], an array a [List], a number a [Long]
 * or a [Double], and `null` is null. The reader keeps the open objects and arrays on a stack of its own instead of the
 * call stack, so that it reads a value nested to any depth.
 */
object Json {
    // ADR-033 the text is in memory already, so no limit on its nesting, its strings, its names, and its numbers
    private val UNLIMITED =
        StreamReadConstraints
            .builder()
            .maxNestingDepth(Int.MAX_VALUE)
            .maxStringLength(Int.MAX_VALUE)
            .maxNameLength(Int.MAX_VALUE)
            .maxNumberLength(Int.MAX_VALUE)
            .build()

    // ADR-033 the hash of a review record covers these bytes, so every release writes a control character the same way
    private val FACTORY: JsonFactory =
        JsonFactoryBuilder()
            .streamReadConstraints(UNLIMITED)
            .characterEscapes(Escapes())
            .disable(JsonWriteFeature.WRITE_HEX_UPPER_CASE)
            .build()

    /** The value of the JSON [text]. Throws [JsonException] with the line for a text that is not one JSON value. */
    fun parse(text: String): Any? = read(text) {}

    /**
     * The string values of the JSON [text] in their order, without the member names, each with the number of its line.
     * Like [parse], it throws [JsonException] for a text that is not JSON.
     */
    fun strings(text: String): List<Pair<Int, String>> =
        buildList { read(text) { add(it.currentTokenLocation().lineNr to it.text) } }

    /** Writes [value] as compact JSON. */
    fun write(value: Any?): String = write(value, null)

    /** Writes [value] as JSON with each member of an object and each element of an array on a line of its own. */
    fun pretty(value: Any?): String {
        val indenter = DefaultIndenter("  ", "\n")
        val separators =
            PrettyPrinter.DEFAULT_SEPARATORS
                .withObjectFieldValueSpacing(Separators.Spacing.AFTER)
                .withObjectEmptySeparator("")
                .withArrayEmptySeparator("")
        return write(value, DefaultPrettyPrinter(separators).withObjectIndenter(indenter).withArrayIndenter(indenter))
    }

    class JsonException(
        message: String,
        cause: Throwable? = null
    ) : IllegalArgumentException(message, cause)

    private fun read(
        text: String,
        onString: (JsonParser) -> Unit
    ): Any? =
        FACTORY.createParser(text).use { parser ->
            val values =
                try {
                    values(parser, onString)
                } catch (e: JsonProcessingException) {
                    throw JsonException("line ${parser.currentLocation().lineNr}: ${e.originalMessage}", e)
                }
            if (values.size != 1) {
                throw JsonException("line ${parser.currentLocation().lineNr}: ${values.size} values instead of one")
            }
            values.single()
        }

    private fun values(
        parser: JsonParser,
        onString: (JsonParser) -> Unit
    ): List<Any?> {
        val values = mutableListOf<Any?>()
        val open = ArrayDeque<(Any?) -> Unit>()
        open.addLast { values += it }
        generateSequence { parser.nextToken() }.forEach { token ->
            when (token) {
                JsonToken.START_OBJECT -> {
                    val members = linkedMapOf<String, Any?>()
                    open.last()(members)
                    open.addLast { members[parser.currentName()] = it }
                }

                JsonToken.START_ARRAY -> {
                    val elements = mutableListOf<Any?>()
                    open.last()(elements)
                    open.addLast { elements += it }
                }

                JsonToken.END_OBJECT, JsonToken.END_ARRAY -> {
                    open.removeLast()
                }

                JsonToken.VALUE_STRING -> {
                    open.last()(parser.text)
                    onString(parser)
                }

                JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT -> {
                    open.last()(parser.text.toLongOrNull() ?: parser.text.toDouble())
                }

                JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE -> {
                    open.last()(token == JsonToken.VALUE_TRUE)
                }

                JsonToken.VALUE_NULL -> {
                    open.last()(null)
                }

                else -> {}
            }
        }
        return values
    }

    private fun write(
        value: Any?,
        printer: PrettyPrinter?
    ): String {
        val out = StringWriter()
        FACTORY.createGenerator(out).use { generator ->
            generator.prettyPrinter = printer
            write(generator, value)
        }
        return out.toString()
    }

    private fun write(
        generator: JsonGenerator,
        value: Any?
    ) {
        when (value) {
            null -> {
                generator.writeNull()
            }

            is Boolean -> {
                generator.writeBoolean(value)
            }

            is Number -> {
                generator.writeNumber(value.toString())
            }

            is Map<*, *> -> {
                generator.writeStartObject()
                value.forEach { [key, item] ->
                    generator.writeFieldName(key.toString())
                    write(generator, item)
                }
                generator.writeEndObject()
            }

            is Iterable<*> -> {
                generator.writeStartArray()
                value.forEach { write(generator, it) }
                generator.writeEndArray()
            }

            else -> {
                generator.writeString(value.toString())
            }
        }
    }

    private class Escapes : CharacterEscapes() {
        private val codes =
            standardAsciiEscapesForJSON().also {
                it['\b'.code] = ESCAPE_STANDARD
                it['\u000c'.code] = ESCAPE_STANDARD
            }

        override fun getEscapeCodesForAscii(): IntArray = codes

        override fun getEscapeSequence(ch: Int): SerializableString? = null
    }
}
