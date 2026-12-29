package app.john.clinical

import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class JournalEditingTest {
    private val registry = JournalSyntax.registry(JournalSyntax.CURRENT)!!
    private val fact = registry["ф"]!!
    private val decision = registry["d"]!!
    private val plain = JournalSyntax.plain

    private fun String.edit(type: JournalType, start: Int, end: Int = start, mode: BlockInput = BlockInput.APPLY) =
        requireNotNull(JournalEditing(this).apply(type, start, end, mode))

    @Test
    fun emptyDocumentAndLastEmptyLine() {
        for (text in listOf("", "текст\n", "текст\r\n")) {
            val edit = text.edit(fact, text.length)
            assertEquals(text + "Факт: ", edit.text)
            assertEquals(edit.text.length, edit.start)
            assertEquals(edit.start, edit.end)
        }
    }

    @Test
    fun emptyLineBeforePlainTextDoesNotAbsorbIt() {
        val edit = "до\n\nпісля".edit(fact, 3)
        assertEquals("до\nФакт: \n***\nпісля", edit.text)
        assertEquals("до\nФакт: ".length, edit.start)
        assertEquals(listOf(plain, fact, plain), parseJournal(edit.text).map { it.type })
    }

    @Test
    fun prefixChangePreservesUnicodeCursorAndRepeatIsIdempotent() {
        val text = "🌡️ ЧСС 150"
        val offset = text.indexOf("150")
        val edit = text.edit(fact, offset)
        assertEquals("Факт: $text", edit.text)
        assertEquals("150", edit.text.substring(edit.start))
        val same = edit.text.edit(fact, edit.start)
        assertEquals(edit.text, same.text)
        assertEquals(edit.start, same.start)
        val removed = same.text.edit(plain, same.start)
        assertEquals(text, removed.text)
        assertEquals(offset, removed.start)
    }

    @Test
    fun retypeAliasAndPreserveWhitespace() {
        val text = "Думка:   Можлива динаміка."
        val edit = text.edit(registry["і"]!!, text.indexOf("дин"))
        assertEquals("Інтерпретація:   Можлива динаміка.", edit.text)
        assertEquals("динаміка.", edit.text.substring(edit.start))
        assertEquals("F:ЧСС", "F:ЧСС".edit(fact, 3).text)
        assertEquals("Рішення:ЧСС", "F:ЧСС".edit(decision, 1).text)
    }

    @Test
    fun partialSelectionChangesEntireLineKeepingSelectedTextInBothDirections() {
        for ((start, end) in listOf(4 to 7, 7 to 4)) {
            val edit = "ЧСС 150 зараз".edit(fact, start, end)
            assertEquals("Факт: ЧСС 150 зараз", edit.text)
            assertEquals(start + 6, edit.start)
            assertEquals(end + 6, edit.end)
        }
    }

    @Test
    fun selectedFullLinesWrapAsOneAndPreserveFollowingText() {
        val lines = "ЧСС 150\nЧНК 1\nЧДР 25"
        val edit = lines.edit(fact, 0, lines.length)
        assertEquals("Факт:\n$lines\n***", edit.text)
        assertEquals(lines, edit.text.substring(edit.start, edit.end))
        assertEquals(listOf<Int?>(null), edit.origins)
        val surrounded = "до\n$lines\nпісля".edit(fact, 3, 4 + lines.length)
        assertEquals("до\nФакт:\n$lines\n***\nпісля", surrounded.text)
        assertEquals(listOf(0, null, 4), surrounded.origins)
    }

    @Test
    fun cursorInBodyOrGapTargetsHeaderAndSplitRetiresId() {
        val body = "- **А**\r\n\r\n- Б"
        val text = "f:\r\n$body\r\n***\r\nпісля"
        val edit = text.edit(decision, text.indexOf("Б"))
        assertEquals("Рішення:\r\n$body\r\n***\r\nпісля", edit.text)
        assertEquals('Б', edit.text[edit.start])
        assertEquals(0, JournalEditing(text).active(text.indexOf("\r\n\r\n") + 2))
        val split = text.edit(plain, text.indexOf("Б"))
        assertEquals("$body\r\nпісля", split.text)
        assertEquals(listOf(null, null, 1), split.origins)
    }

    @Test
    fun untypingProtectsPreviousMultilineAndLiteralMarker() {
        val edit = "th:\nрядок\nd: f: буквально".edit(plain, 12)
        assertEquals("th:\nрядок\n***\n\\f: буквально", edit.text)
        assertEquals("f: буквально", parseJournal(edit.text).last().content)
        assertEquals(listOf(0, 1), edit.origins)
    }

    @Test
    fun insertAfterCurrentBlockOrAfterExplicitTerminator() {
        val text = "f:\nA\nB\n***\nдалі"
        val edit = text.edit(decision, 3, mode = BlockInput.NEW)
        assertEquals("f:\nA\nB\n***\nРішення: \n***\nдалі", edit.text)
        assertEquals(listOf(0, null, 1), edit.origins)
        val plainEdit = "f:\nA".edit(plain, 3, mode = BlockInput.NEW)
        assertEquals("f:\nA\n***\n", plainEdit.text)
        assertEquals(plainEdit.text.length, plainEdit.start)
    }

    @Test
    fun multilineTemplateStartsInsideBody() {
        val edit = "".edit(fact, 0, mode = BlockInput.MULTILINE)
        assertEquals("Факт:\n\n***", edit.text)
        assertEquals("Факт:\n".length, edit.start)
        val middle = "до\nпісля".edit(fact, 1, mode = BlockInput.MULTILINE)
        assertEquals("до\nФакт:\n\n***\nпісля", middle.text)
    }

    @Test
    fun markdownFencesStayIntactAndListsCanBeGrouped() {
        val code = "```md\nf: код\n***\n```"
        assertNull(JournalEditing(code).apply(fact, code.indexOf("код")))
        assertNull(JournalEditing(code).apply(fact, 0, code.indexOf("\n***")))
        assertEquals(code, parseJournal(code.edit(fact, 0, code.length).text).single().content)
        val list = "- [x] один\n- два"
        assertEquals(list, parseJournal(list.edit(fact, 0, list.length).text).single().content)
        assertNull(JournalEditing("~~~\n").apply(decision, 4))
    }

    @Test
    fun removingTypePreservesMarkdownIndentationAndDoesNotOpenAFence() {
        for (line in listOf("    code", "\t- вкладений пункт", "  f: текст")) {
            val typed = line.edit(fact, line.length)
            val restored = typed.text.edit(plain, typed.start)
            assertEquals(line, restored.text)
            assertEquals(line.length, restored.start)
        }
        assertNull(JournalEditing("f: ~~~\nd: далі").apply(plain, 1))
        assertNull(JournalEditing("f: ```").apply(plain, 1))
    }

    @Test
    fun followingMarkerAlreadyClosesTheInsertedHeader() {
        val edit = "до\n\nd: потім".edit(fact, 3)
        assertEquals("до\nФакт: \nd: потім", edit.text)
        assertEquals(listOf(0, null, 1), edit.origins)
    }

    @Test
    fun repeatedCommandsNeverDuplicateOrDropBody() {
        val body = "📝 **дані**: 14:35 #огляд"
        var text = body
        repeat(120) { i ->
            val edit = text.edit(listOf(fact, decision, plain)[i % 3], text.length)
            text = edit.text
            assertEquals(body, parseJournal(text).single().content)
            assertEquals(text.length, edit.start)
        }
        assertEquals(body, text)
    }
}
