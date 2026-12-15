package de.seuhd.codeslop.cli.lang.xml

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * XML, including Apple property lists, XML schemas, and XML stylesheets. A comment is a block between `<!--` and `-->`,
 * and a CDATA section is a string, in which `<!--` does not open a comment. It has no test convention.
 */
class XmlLanguage : LanguageAdapter {
    override val id = "xml"
    override val extensions = setOf("xml", "plist", "xsd", "xsl", "xslt")
    override val syntax =
        Syntax.CLike(
            lineComments = emptyList(),
            blockComment = "<!--" to "-->",
            nestedBlockComments = false,
            strings = listOf(StringForm("<![CDATA[", "]]>", escapes = false, multiLine = true))
        )
}
