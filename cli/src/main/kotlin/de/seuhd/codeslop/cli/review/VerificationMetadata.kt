package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.checks.markdown.Versions
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The file `gradle/verification-metadata.xml` as an XML parser reads it, split into the code-slop components and the
 * rest of the file (ADR 009). The comparison works on XML nodes rather than lines, so that the line layout cannot hide
 * an element. Whitespace-only text between two elements does not count.
 */
class VerificationMetadata private constructor(
    private val rest: Document,
    private val components: List<Component>
) {
    private class Component(
        val name: String,
        val version: String,
        val element: Element
    )

    /**
     * Whether the change from this file to [new] only moves code-slop components to later versions, following the
     * rules for exempt changes in `docs/reviews/push-check.md`.
     */
    fun moves(new: VerificationMetadata): Boolean {
        val old = keyed()
        val next = new.keyed()
        return old != null &&
            next != null &&
            rest.isEqualNode(new.rest) &&
            declaration == new.declaration &&
            old.all { (key, component) ->
                next[key]?.element?.isEqualNode(component.element) ?: new.hasLater(component)
            } &&
            next.filterKeys { it !in old }.values.all { precedes(it) && written(it.element) }
    }

    private val declaration get() = listOf(rest.xmlVersion, rest.xmlEncoding, rest.xmlStandalone)

    private fun keyed(): Map<Pair<String, String>, Component>? =
        components.associateBy { it.name to it.version }.takeIf { it.size == components.size }

    private fun hasLater(component: Component): Boolean =
        components.any { it.name == component.name && later(it.version, component.version) }

    private fun precedes(component: Component): Boolean {
        val versions = components.filter { it.name == component.name }.map { it.version }
        return versions.isNotEmpty() && versions.all { later(component.version, it) }
    }

    companion object {
        private const val GROUP = "de.seuhd.codeslop"
        private const val DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl"
        private const val XML_SPACE = " \t\r\n"

        // ADR-009 comments, CDATA sections, processing instructions, and tags of well-formed XML, with possessive
        // quantifiers so that a long tag does not take one stack frame per character
        private val MARKUP =
            Regex(
                """<!--.*?-->|<!\[CDATA\[.*?]]>|<\?.*?\?>|<(?:"[^"]*+"|'[^']*+'|[^'">]++)*+>""",
                RegexOption.DOT_MATCHES_ALL
            )

        // ADR-009 the elements that Gradle writes in a component
        private val WRITTEN =
            setOf("artifact", "md5", "sha1", "sha256", "sha512", "also-trust", "pgp", "ignored-keys", "ignored-key")

        /**
         * The metadata in [text], or null when [text] is not well-formed XML, declares a document type, or has a
         * reference in element text.
         */
        fun parse(text: String): VerificationMetadata? {
            val document = document(text) ?: return null
            removeSpace(document)
            val root = document.documentElement
            val components =
                root
                    .children("components")
                    .flatMap { it.children("component") }
                    .filter { it.getAttribute("group") == GROUP }
            components.forEach { it.parentNode.removeChild(it) }
            return VerificationMetadata(
                document,
                components.map { Component(it.getAttribute("name"), it.getAttribute("version"), it) }
            )
        }

        // ADR-009 Gradle reads element text in parts split at each reference, and only the last part counts
        private fun document(text: String): Document? {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.setFeature(DISALLOW_DOCTYPE, true)
            val builder = factory.newDocumentBuilder()
            // ADR-009 a fatal error ends the parse, as in the Gradle reader, and the parser does not print errors
            builder.setErrorHandler(DefaultHandler())
            val document =
                try {
                    builder.parse(InputSource(StringReader(text)))
                } catch (_: SAXException) {
                    null
                } catch (_: IOException) {
                    null
                }
            return document?.takeIf { '&' !in MARKUP.replace(text, "") }
        }

        private fun removeSpace(node: Node) {
            for (child in node.childList()) {
                if (child.nodeType == Node.TEXT_NODE && child.textContent.all { it in XML_SPACE }) {
                    node.removeChild(child)
                } else {
                    removeSpace(child)
                }
            }
        }

        private fun written(component: Element): Boolean {
            val elements = component.getElementsByTagNameNS("*", "*")
            return (0 until elements.length).all { elements.item(it).localName in WRITTEN }
        }

        private fun later(
            version: String,
            other: String
        ): Boolean = (Versions.compare(version, other) ?: 0) > 0

        private fun Node.childList(): List<Node> = (0 until childNodes.length).map(childNodes::item)

        private fun Element.children(name: String): List<Element> =
            childList().filterIsInstance<Element>().filter { it.localName == name }
    }
}
