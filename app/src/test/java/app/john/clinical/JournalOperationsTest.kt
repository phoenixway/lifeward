package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.markdown.journalSections
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class JournalOperationsTest {
    private val data = Workspace(cases = listOf(ClinicalCase("c", "Кейс", "")))
    private val entry = JournalEntry("e", "c", 42, "Огляд", "ЧСС 150\nЧСС 150\nd: План #День\nq: Стан?",
        tags = listOf("огляд", "До опрацювання"), syntaxVersion = 1)
    private val saved = data.saveJournalEntry(entry)
    private val Workspace.event get() = journalEntries.single()
    private val fact = JournalSyntax.registry(1)!!["f"]!!

    private fun changeType(base: JournalEntry, orders: Set<Int>, type: JournalType): JournalDraft {
        val draft = JournalDraft(base.forEditing(), emptyMap())
        val edit = requireNotNull(JournalEditing(base.markdown, base.syntaxVersion).retype(orders, type, 0))
        return JournalDraft.decode(draft.apply(edit, base).encode())
    }

    @Test
    fun retypeOnlySecondTwinAndRecoverExplicitIdsAfterDraftReopen() {
        val marked = saved.reviewJournalEntry(saved.event, true, setOf(1))
        val draft = changeType(marked.event, setOf(1), fact)
        val result = marked.saveJournalEntry(draft.entry, draft.explicitIds).event
        assertEquals("ЧСС 150\nФакт: ЧСС 150\nd: План #День\nq: Стан?", result.markdown)
        assertEquals(saved.event.blockIds, result.blockIds)
        assertEquals(listOf(result.blockIds!![1]), result.reviewBlocks)
        assertFalse(result.reviewEntry)
        assertEquals(setOf(1), draft.locate(marked.event, setOf(1)))
    }

    @Test
    fun batchRetypeKeepsSeparateBoundariesAndAllIds() {
        val draft = changeType(saved.event, setOf(3, 0, 1), fact)
        val event = saved.saveJournalEntry(draft.entry, draft.explicitIds).event
        assertEquals(saved.event.blockIds, event.blockIds)
        assertEquals(listOf("observation", "observation", "decision", "observation"),
            event.savedBlocks().map { it.block.type.id })
        val back = changeType(event, setOf(0, 1, 3), JournalSyntax.plain)
        assertEquals(event.blockIds, back.explicitIds)
        assertEquals("ЧСС 150\nЧСС 150\nd: План #День\nСтан?", back.entry.markdown)
    }

    @Test
    fun copyingUsesDocumentOrderAndNoTechnicalMetadata() {
        val blocks = parseJournal(entry.markdown)
        val selected = linkedSetOf(3, 0, 2)
        assertEquals("ЧСС 150\nПлан #День\nСтан?", entry.copyBlocks(selected, false))
        assertEquals("ЧСС 150\nd: План #День\nq: Стан?", entry.copyBlocks(selected, true))
        val multi = entry.copy(markdown = "ф:\nтекст\n***\nдалі")
        assertEquals(multi.markdown, multi.copyBlocks(setOf(1, 0), true))
        assertFalse(BlockOperation.EDIT.available(saved.event, blocks, 0))
        assertTrue(BlockOperation.MARK.available(saved.event, blocks, 1))
        assertTrue(BlockOperation.UNMARK.available(saved.event, blocks, 1))
    }

    @Test
    fun flagsAreIndependentOfUserTagsAndOfEachOther() {
        assertFalse(saved.event.needsReview)
        val all = saved.reviewJournalEntry(saved.event, true, setOf(0, 2)).reviewJournalEntry(saved.event, true)
        val some = all.reviewJournalEntry(all.event, false)
        assertTrue(some.event.needsReview)
        assertFalse(some.event.reviewEntry)
        assertEquals(listOf(0, 2), JournalFilter(review = true).fragments(some.event))
        val cleared = some.reviewJournalEntry(some.event, false, setOf(2, 0))
        assertEquals(saved, cleared)
        assertTrue(data.saveJournalEntry(entry, markForReview = true).event.reviewEntry)
        assertEquals(saved, saved.reviewJournalEntry(saved.event.copy(caseId = "other"), true))
    }

    @Test
    fun reviewCombinesWithTypeAndTagFiltersWithoutChangingSource() {
        val filter = JournalFilter(setOf("question", "decision"), tag = "ДЕНЬ")
        assertEquals(listOf(2, 3), filter.fragments(saved.event))
        assertEquals(listOf(0, 1), JournalFilter(setOf("plain")).fragments(saved.event))
        assertNull(filter.copy(tag = "інший").fragments(saved.event))
        assertNull(filter.copy(review = true).fragments(saved.event))
        val marked = saved.event.markBlocks(setOf(0, 3), true)
        val matches = filter.copy(review = true, tag = "огляд").fragments(marked)!!
        assertEquals(listOf(3), matches)
        assertEquals("Стан?", journalSections(marked.markdown, 1, matches).single().markdown)
        assertEquals(entry.markdown, marked.markdown)
    }

    @Test
    fun ambiguousDeletionPromotesReviewAndDoesNotRetargetMissingBlock() {
        val marked = saved.reviewJournalEntry(saved.event, true, setOf(1))
        val draft = JournalDraft(entry.copy(markdown = entry.markdown.substringAfter('\n')), emptyMap())
        assertNull(draft.locate(marked.event, setOf(1)))
        assertNull(draft.locate(marked.event, setOf(999)))
        val next = marked.saveJournalEntry(draft.entry).event
        assertTrue(next.reviewMoved && next.reviewEntry)
        assertNull(next.reviewBlocks)
        assertFalse(next.markEntry(false).needsReview)
        assertFalse(next.markEntry(false).reviewMoved)
    }

    @Test
    fun splitAndMergeRetireAmbiguousFlagsWithoutLosingObligation() {
        val multi = data.saveJournalEntry(entry.copy(markdown = "ф:\nA\nB\n***\nкінець"))
        val marked = multi.reviewJournalEntry(multi.event, true, setOf(0, 1))
        val split = changeType(marked.event, setOf(0), JournalSyntax.plain)
        val next = marked.saveJournalEntry(split.entry, split.explicitIds).event
        assertEquals("A\nB\nкінець", next.markdown)
        assertTrue(next.reviewMoved)
        assertEquals(listOf(marked.event.blockIds!!.last()), next.reviewBlocks)
        val twins = saved.reviewJournalEntry(saved.event, true, setOf(1))
        val merge = JournalEditing(entry.markdown).apply(fact, 0, entry.markdown.indexOf("\nd:"))!!
        val draft = JournalDraft(entry, emptyMap()).apply(merge, twins.event)
        assertTrue(twins.saveJournalEntry(draft.entry, draft.explicitIds).event.reviewMoved)
    }

    @Test
    fun longDraftPreservesEditsAndLocatesMovedTarget() {
        val text = "додано 🌿\n".repeat(1200) + entry.markdown
        val draft = JournalDraft(entry.copy(markdown = text), mapOf("огляд" to "⭐"))
        val restored = JournalDraft.decode(draft.encode())
        assertEquals(draft, restored)
        assertEquals(setOf(1202), restored.locate(saved.event, setOf(2)))
        val changed = restored.apply(JournalEditing(text).retype(setOf(1202), fact, 0)!!, saved.event)
        assertTrue(changed.entry.markdown.startsWith("додано 🌿\n".repeat(1200)))
        assertEquals(saved.event.blockIds!![2], changed.explicitIds!![1202])
    }

    private fun export(workspace: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(workspace, it)
        it.toString("UTF-8")
    }

    @Test
    fun snapshotAndBackupPreserveFlagsAndRejectUnknownIds() {
        val current = saved.reviewJournalEntry(saved.event, true, setOf(1, 2)).reviewJournalEntry(saved.event, true)
        val file = export(current)
        assertEquals(current, WorkspaceBackup.read(file.byteInputStream()))
        assertEquals(current, WorkspaceCodec.decode(WorkspaceCodec.encode(current)))
        val invalid = file.replace("\"reviewBlocks\":[", "\"reviewBlocks\":[\"missing\",")
        assertNotEquals(file, invalid)
        assertThrows(IllegalArgumentException::class.java) { WorkspaceBackup.read(invalid.byteInputStream()) }
    }

    @Test
    fun previousV2FilesDefaultToNoFlags() {
        val old = export(saved).replace("\"version\":11", "\"version\":2")
            .replace(",\"reviewEntry\":false,\"reviewBlocks\":null,\"reviewMoved\":false", "")
        assertFalse(old.contains("reviewBlocks"))
        assertEquals(saved, WorkspaceBackup.read(old.byteInputStream()))
        val snapshot = WorkspaceCodec.encode(saved).replace(",\"reviewEntry\":false,\"reviewMoved\":false", "")
        assertFalse(snapshot.contains("reviewEntry"))
        assertEquals(saved, WorkspaceCodec.decode(snapshot))
    }

    @Test
    fun markingLegacyLineDoesNotActivateMarkers() {
        val old = data.saveJournalEntry(entry.copy(syntaxVersion = 0))
        val marked = old.reviewJournalEntry(old.event, true, setOf(2))
        assertEquals(0, marked.event.syntaxVersion)
        assertTrue(marked.event.savedBlocks().all { it.block.type == JournalSyntax.plain })
        assertEquals(marked, WorkspaceBackup.read(export(marked).byteInputStream()))
        assertEquals(entry.markdown, marked.event.markdown)
    }
}
