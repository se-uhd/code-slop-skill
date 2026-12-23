package de.seuhd.codeslop.cli.util

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CsvTest {
    @Test
    fun `quotes a field with a comma, a quote, a CR, or an LF, and reads each field back`() {
        val records =
            listOf(
                listOf("plain", "a,b", "say \"hi\"", "two\nlines", "cr\rx"),
                listOf("", "last")
            )

        val text = Csv.format(records)

        assertThat(text).isEqualTo("plain,\"a,b\",\"say \"\"hi\"\"\",\"two\nlines\",\"cr\rx\"\n,last\n")
        assertThat(Csv.parse(text).map { it.fields }).isEqualTo(records)
    }

    @Test
    fun `quotes a field that starts with a comma or a quote, and reads an empty first field`() {
        val records = listOf(listOf(",lead", "\"q"), listOf("", "x"))

        val text = Csv.format(records)

        assertThat(text).isEqualTo("\",lead\",\"\"\"q\"\n,x\n")
        assertThat(Csv.parse(text).map { it.fields }).isEqualTo(records)
        assertThat(Csv.parse(",x").map { it.fields }).containsExactly(listOf("", "x"))
    }

    @Test
    fun `writes a record of one empty field as a quoted field, which an empty line would lose`() {
        val text = Csv.format(listOf(listOf("")))

        assertThat(text).isEqualTo("\"\"\n")
        assertThat(Csv.parse(text)).containsExactly(Csv.Record(1, listOf("")))
    }

    @Test
    fun `reads CRLF, skips empty lines, and numbers each record by its first line`() {
        val records = Csv.parse("a,b\r\n\r\n\"x\ny\",z\n\nlast,\nend")

        assertThat(records.map { it.line to it.fields }).containsExactly(
            1 to listOf("a", "b"),
            3 to listOf("x\ny", "z"),
            6 to listOf("last", ""),
            7 to listOf("end")
        )
    }

    @Test
    fun `marks a record that breaks RFC 4180 and reads the records on the next lines`() {
        val records = Csv.parse("a\"b,c\n\"x\"y,z\nlone\rcr\nok,1\n\"open,2\nmore\n")

        assertThat(records).containsExactly(
            Csv.Record(1, null),
            Csv.Record(2, null),
            Csv.Record(3, null),
            Csv.Record(4, listOf("ok", "1")),
            Csv.Record(5, null)
        )
    }

    @Test
    fun `reads no record from an empty text`() {
        assertThat(Csv.parse("")).isEmpty()
        assertThat(Csv.parse("\n\r\n")).isEmpty()
    }
}
