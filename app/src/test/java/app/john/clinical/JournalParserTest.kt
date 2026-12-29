package app.john.clinical

import app.john.clinical.markdown.journalSections
import app.john.clinical.markdown.parseLinkedSections
import org.commonmark.node.Link
import org.commonmark.parser.Parser
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class JournalParserTest {
    private fun types(source: String) = parseJournal(source).map { it.type.id }

    @Test
    fun plainLinesAreIndependentAndBlankLinesAreGaps() {
        assertTrue(parseJournal("").isEmpty())
        assertTrue(parseJournal(" \t\r\n\n").isEmpty())
        assertEquals(listOf("plain"), types("ЧСС 150"))
        val source = "ЧСС 150\nСхоже тахікардія пройшла\n\nЧНК 1 ЧДР 25"
        val blocks = parseJournal(source)
        assertEquals(3, blocks.size)
        assertTrue(blocks.all { it.kind == JournalSyntaxKind.PLAIN && it.type.id == "plain" })
        assertEquals(source, journalSections(source, 1).single().markdown)
    }

    @Test
    fun fullAndShortFormsAreEquivalentAndEndAtTheLineBreak() {
        for (marker in listOf("f", "F", "ф", "Факт", "ФАКТ", "Факти", "Спостереження", "Дано")) {
            val (block, plain) = parseJournal("$marker:ЧСС 150\nдалі",1)
            assertEquals("observation", block.type.id)
            assertEquals(JournalSyntaxKind.SINGLE, block.kind)
            assertEquals("ЧСС 150", block.content)
            assertEquals("plain", plain.type.id)
        }
        assertEquals(journalSections("Факт:   ЧСС 150", 1), journalSections("ф:ЧСС 150", 1))
    }

    @Test
    fun registryResolvesEveryAliasAndRejectsCollisions() {
        assertEquals(14, JournalSyntax.typesV1.size)
        for (type in JournalSyntax.typesV1) {
            for (alias in type.aliases) assertEquals(listOf(type.id), parseJournal("${alias.uppercase()}: текст",1).map { it.type.id })
        }
        for (apostrophe in listOf("'", "ʼ", "’")) assertEquals(listOf("reminder"), types("Пам${apostrophe}ятка: текст"))
        val conflict = JournalSyntax.plain.copy(id = "other", aliases = listOf("ПАМ’ЯТКА"))
        assertThrows(IllegalArgumentException::class.java) { JournalRegistry(JournalSyntax.typesV1 + conflict) }
        assertThrows(IllegalArgumentException::class.java) { JournalRegistry(JournalSyntax.typesV1 + JournalSyntax.plain) }
    }

    @Test
    fun onlyKnownPrefixesAtColumnZeroStartBlocks() {
        val lines = listOf("Можливі хвороби:", "АТ: 120/65", "14:35", "https://example.com", "тут f: X", " d: текст")
        val text = lines.joinToString("\n")
        assertEquals(List(lines.size) { "plain" }, types(text))
        val (first, last) = parseJournal("Факт: \t\n$text\n\nкінець\nі: далі")
        assertEquals(JournalSyntaxKind.MULTILINE, first.kind)
        assertEquals("$text\n\nкінець", first.content)
        assertEquals("interpretation", last.type.id)
    }

    @Test
    fun explicitTerminatorIsConsumedOnlyInsideMultiline() {
        val body = "Можливі хвороби:\n- ФІП\n- анемія\n- глистова інвазія"
        val source = "Роздуми:\n$body\n***\nЧДР 25\n***\nдалі"
        assertEquals(listOf("reflection", "plain", "plain", "plain"), types(source))
        val sections = journalSections(source, 1)
        assertEquals(listOf(body, "ЧДР 25\n***\nдалі"), sections.map { it.markdown })
        assertEquals("Роздуми:\n$body", parseJournal(source).first().rawText)
    }

    @Test
    fun escapeIsLiteralInContentAndPreservedInSource() {
        val source = "\\f: текст\nРоздуми:\n\\Рішення: текст\n\\АТ: 10"
        val (plain, multi) = parseJournal(source)
        assertEquals("\\f: текст", plain.rawText)
        assertEquals("f: текст", plain.content)
        assertEquals("Рішення: текст\n\\АТ: 10", multi.content)
        assertEquals("f: текст", journalSections(source, 1).first().markdown)
    }

    @Test
    fun fencedCodeProtectsMarkersEscapesAndTerminators() {
        val code = "  ````kotlin\nf: code\n***\n```\n\\d: code\n````"
        assertTrue(types(code).all { it == "plain" })
        assertEquals(code, journalSections(code, 1).single().markdown)
        val sections = journalSections("th:\n$code\nq: далі", 1)
        assertEquals(code, sections.first().markdown)
        assertEquals("question", sections.last().type?.id)
        assertEquals(listOf("reflection", "decision"), types("th:\n~~~\nf: literal\n~~~\nd: end"))
        assertEquals(listOf("observation"), types("f:\n~~~\nd: code\n***"))
        assertEquals(listOf("plain", "decision"), types("```bad`info\nd: end"))
    }

    @Test
    fun unfinishedBlocksRemainAddressable() {
        for (source in listOf("f:", "f:  ", "Факт:\r\n", "Факт:\n\n")) {
            val block = parseJournal(source).single()
            assertEquals(JournalSyntaxKind.MULTILINE, block.kind)
            assertTrue(block.content.isBlank())
        }
        assertEquals(listOf("observation", "decision"), types("f:\nd:"))
    }

    @Test
    fun rangesAndGapsRoundTripUnicodeAndMixedLineEndings() {
        val source = "\r\n  🔬\r\nф:  **Огляд**  \nРоздуми:\r\nперший\r\n\r\nрядок 🌿\r\n***\n\nкінець  \r\n"
        val blocks = parseJournal(source)
        assertEquals("перший\r\n\r\nрядок 🌿", blocks[2].content)
        assertEquals(source, buildString {
            var end = 0
            for (block in blocks) {
                assertEquals(block.rawText, source.substring(block.sourceRange))
                append(source, end, block.sourceRange.first)
                append(block.rawText)
                end = block.sourceRange.last + 1
            }
            append(source, end, source.length)
        })
    }

    @Test
    fun manyPlainLinesRemainOneMarkdownSection() {
        val markdown = "# Заголовок\n\n> цитата\n> **текст**\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n" +
            (1..800).joinToString("\n") { "- [ ] [огляд $it](https://example.com)" }
        val blocks = parseJournal(markdown)
        assertEquals(806, blocks.size)
        assertEquals(markdown, journalSections(markdown, 1).single().markdown)
    }

    @Test
    fun referenceLinksResolveAcrossSectionsWithoutRenderingBoundaries() {
        val parser = Parser.builder().build()
        val source = "f: [опис][doc]\nq: перевірити?\n\n[doc]: https://example.com"
        val sections = journalSections(source, 1)
        val documents = requireNotNull(parseLinkedSections(sections, parser::parse))
        assertEquals(3, documents.size)
        val link = documents.first().firstChild.firstChild as Link
        assertEquals("https://example.com", link.destination)
        assertNull(documents.first().firstChild.next)
        assertNull(parseLinkedSections(journalSections("f: ~~~\n[doc]: https://example.com", 1), parser::parse))
    }

    @Test
    fun clinicalExampleHasTenBlocks() {
        val source = """
            ЧСС 150
            Схоже тахікардія пройшла
            ЧНК 1 ЧДР 25

            Факт:
            Температура 38.4
            Активність знизилася

            Інтерпретація: Попередня модель потребує уточнення

            Роздуми:
            Можливі пояснення:
            - Варіант А
            - Варіант Б
            - Варіант В
            ***
            ЧДР 25
            q: Чи змінилася динаміка?
            d: Повторно оцінити ситуацію.
            a: Повторити огляд через 20 хвилин.
        """.trimIndent()
        assertEquals(
            listOf("plain", "plain", "plain", "observation", "interpretation",
                "reflection", "plain", "question", "decision", "intention"),
            types(source),
        )
    }
}
