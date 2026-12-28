package app.john.clinical.markdown

import app.john.clinical.model.JournalSyntax
import app.john.clinical.model.JournalSyntaxKind
import app.john.clinical.model.JournalType
import app.john.clinical.model.parseJournal
import org.commonmark.node.Document
import org.commonmark.node.HtmlBlock
import org.commonmark.node.Node

internal data class JournalSection(val type: JournalType?, val markdown: String, val multiline: Boolean = false)

// A list, quote, table or fence may span many separately addressable plain lines.
internal fun journalSections(source: String, version: Int, visible: List<Int> = emptyList()): List<JournalSection> {
    if (visible.isEmpty() && version == JournalSyntax.LEGACY) return listOf(JournalSection(null, source))
    val blocks = parseJournal(source, version)
    if (visible.isEmpty() && blocks.all { it.kind == JournalSyntaxKind.PLAIN && it.rawText == it.content }) {
        return listOf(JournalSection(null, source))
    }
    val sections = mutableListOf<JournalSection>()
    val plain = StringBuilder()
    var end = 0
    fun flush() {
        if (plain.isEmpty()) return
        sections += JournalSection(null, plain.toString())
        plain.clear()
    }
    val filter = visible.toSet()
    for ((order, block) in blocks.withIndex()) {
        if (filter.isNotEmpty() && order !in filter) {
            flush()
            continue
        }
        if (block.kind == JournalSyntaxKind.PLAIN) {
            if (plain.isNotEmpty()) plain.append(source, end, block.sourceRange.first)
            plain.append(block.content)
        } else {
            flush()
            sections += JournalSection(block.type, block.content, block.kind == JournalSyntaxKind.MULTILINE)
        }
        end = block.sourceRange.last + 1
    }
    flush()
    return sections
}

// Resolve reference links once in a shared CommonMark document, then render each
// section with its own label. No separator is ever passed to the renderer.
internal fun parseLinkedSections(sections: List<JournalSection>, parse: (String) -> Node): List<Document>? {
    if (sections.size < 2 || sections.none { "]:" in it.markdown }) return null
    var boundary = "<!--journal-->"
    while (sections.any { boundary in it.markdown }) boundary = boundary.replace("journal", "journal.")
    val root = parse(sections.joinToString("\n\n$boundary\n\n") { it.markdown })
    val documents = mutableListOf(Document())
    var node = root.firstChild
    while (node != null) {
        val next = node.next
        if (node is HtmlBlock && node.literal.trim() == boundary) {
            documents.add(Document())
        } else {
            documents.last().appendChild(node)
        }
        node = next
    }
    // An unfinished fence or raw HTML can swallow a boundary. Fall back to the original sections.
    return documents.takeIf { it.size == sections.size }
}
