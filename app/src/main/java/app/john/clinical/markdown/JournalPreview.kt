package app.john.clinical.markdown

import app.john.clinical.model.JournalSyntax
import app.john.clinical.model.JournalSyntaxKind
import app.john.clinical.model.JournalType
import app.john.clinical.model.parseJournal

internal data class JournalSection(val type: JournalType?, val markdown: String, val multiline: Boolean = false)

// A list, quote, table or fence may span many separately addressable plain lines.
internal fun journalSections(source: String, version: Int): List<JournalSection> {
    if (version == JournalSyntax.LEGACY) return listOf(JournalSection(null, source))
    val sections = mutableListOf<JournalSection>()
    val plain = StringBuilder()
    var end = 0
    fun flush() {
        if (plain.isEmpty()) return
        sections += JournalSection(null, plain.toString())
        plain.clear()
    }
    for (block in parseJournal(source, version)) {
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
