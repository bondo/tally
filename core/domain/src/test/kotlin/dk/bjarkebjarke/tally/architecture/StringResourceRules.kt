package dk.bjarkebjarke.tally.architecture

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Translator markup (checklist section 10) in a strings.xml: every format argument sits in `xliff:g` with an `id` and
 * an `example`, and a name that is never translated sits in `xliff:g` with an `id`. aapt strips only the XLIFF 1.2
 * namespace, so only its `g` elements count, under any prefix.
 */
object StringResourceRules {
    private const val XLIFF = "urn:oasis:names:tc:xliff:document:1.2"
    private const val OUTSIDE = "\u0000"
    private val formatArgument = Regex("""%%|%(\d+\$)?[-#+0,(]*\d*(\.\d+)?([a-zA-Z])""")
    private val fixedName = Regex("""\b(Tally|Google Play|Google|JSON|CSV)\b""")

    fun violations(file: File): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val all = factory.newDocumentBuilder().parse(file).getElementsByTagName("*")
        return (0 until all.length)
            .map { all.item(it) as Element }
            .filter { it.tagName == "string" || it.tagName == "item" }
            .flatMap { element -> violationsOf(element).map { "${file.name}: ${label(element)}: $it" } }
    }

    private fun label(element: Element): String =
        if (element.tagName == "item") {
            "${(element.parentNode as Element).getAttribute("name")} ${element.getAttribute("quantity")}".trim()
        } else {
            element.getAttribute("name")
        }

    private fun violationsOf(element: Element): List<String> {
        val groups = mutableListOf<Element>()
        // Text outside every xliff:g, each group replaced by a mark so that text on its two sides cannot join up.
        val bare = textOutside(element, groups)
        val unwrapped =
            (arguments(bare) + fixedName.findAll(bare)).map { "${it.value} is outside xliff:g" }.toList()
        return unwrapped + groups.flatMap(::attributeViolations)
    }

    // `%%` is matched first and dropped, so the second percent sign cannot start an argument.
    private fun arguments(text: String) = formatArgument.findAll(text).filter { it.value != "%%" }

    private fun textOutside(
        node: Node,
        groups: MutableList<Element>,
    ): String {
        val children = node.childNodes
        return (0 until children.length).map(children::item).joinToString("") { child ->
            when {
                child is Element && child.localName == "g" && child.namespaceURI == XLIFF -> {
                    groups += child
                    OUTSIDE
                }

                child is Element -> {
                    textOutside(child, groups)
                }

                child.nodeType == Node.TEXT_NODE || child.nodeType == Node.CDATA_SECTION_NODE -> {
                    child.nodeValue
                }

                else -> {
                    ""
                }
            }
        }
    }

    private fun attributeViolations(group: Element): List<String> {
        val needed =
            if (arguments(group.textContent).any()) listOf("id", "example") else listOf("id")
        return needed
            .filter { group.getAttribute(it).isBlank() }
            .map { "xliff:g around ${group.textContent} has no $it" }
    }
}
