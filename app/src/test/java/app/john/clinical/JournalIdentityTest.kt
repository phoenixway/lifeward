package app.john.clinical

import app.john.clinical.data.JournalDraft
import app.john.clinical.data.WorkspaceBackup
import app.john.clinical.data.WorkspaceCodec
import app.john.clinical.markdown.exportJournalEntry
import app.john.clinical.markdown.journalSections
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class JournalIdentityTest {
    private val data = Workspace(cases = listOf(ClinicalCase("case", "Кейс", "")))
    private val event = JournalEntry("entry", "case", 42, "", "f: ЧСС 150\nінше\nd: огляд",
        tags = listOf("стан"), syntaxVersion = JournalSyntax.CURRENT)
    private val saved = data.saveJournalEntry(event)
    private val Workspace.entry get() = journalEntries.single()
    private val Workspace.ids get() = entry.savedBlocks().map { it.id }
    private fun Workspace.edit(text: String) = saveJournalEntry(entry.copy(markdown = text))

    @Test
    fun insertionMoveDeletionAndTypeChangePreserveUniqueIdentities() {
        val original = saved.ids
        val inserted = saved.edit("новий\n" + event.markdown)
        assertEquals(original, inserted.ids.drop(1))
        assertFalse(inserted.ids.first() in original)
        val moved = inserted.edit("d: огляд\nі: ЧСС 150\nінше")
        assertEquals(listOf(original[2], original[0], original[1]), moved.ids)
        assertEquals(listOf(0, 1, 2), moved.entry.savedBlocks().map { it.order })
        assertTrue(moved.entry.savedBlocks().all { it.entryId == event.id })
    }

    @Test
    fun editsKeepIdentityOnlyWithSupportingContext() {
        assertEquals(saved.ids, saved.edit("f: ЧСС 145\nінше\nd: огляд").ids)
        val replacement = saved.edit("f: ЧСС 150\nнова подія\nd: огляд")
        assertFalse(replacement.ids[1] in saved.ids)
        assertEquals(saved.ids, saved.saveJournalEntry(event.copy(occurredAt = 100)).ids)
    }

    @Test
    fun splitAndMergeDoNotGuessWhichFragmentSurvives() {
        val first = data.saveJournalEntry(event.copy(markdown = "ЧСС 150 і ЧДР 25"))
        val split = first.edit("ЧСС 150\nЧДР 25")
        assertTrue(split.ids.none { it in first.ids })
        val merged = split.edit(first.entry.markdown)
        assertTrue(merged.ids.none { it in split.ids || it in first.ids })
    }

    @Test
    fun duplicatesHaveIndependentIdsAndAmbiguousDeletionGetsFreshId() {
        val twins = saved.edit("f: x\nf: x")
        assertEquals(2, twins.ids.toSet().size)
        assertEquals(twins.ids, twins.edit(twins.entry.markdown).ids)
        assertFalse(twins.edit("f: x").ids.single() in twins.ids)
    }

    private fun export(workspace: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(workspace, it)
        it.toString("UTF-8")
    }

    @Test
    fun previousSnapshotBackupAndDraftStayLiteralUntilExplicitOptIn() {
        val entryJson = """{"id":"entry","caseId":"case","occurredAt":42,"title":"","markdown":"f: #стан","tags":["огляд"],"challengeId":"c"}"""
        val snapshot = """{"cases":[{"id":"case","patient":"А","notes":""}],"activeCaseId":"case","theme":"LIGHT",
            "challenges":[{"id":"c","caseId":"case","title":"Огляд","horizon":"DAY",
                "priorityOrder":0,"createdAt":1,"updatedAt":2,"status":"NEEDS_PLANNING","immediate":false,"response":"Стратегія"}],
            "actions":[],"notes":[],"journalTagIcons":{"стан":"!"},"journalEntries":[$entryJson]}"""
        val file = """{"format":"app.john.clinical","version":1,"workspace":$snapshot}"""
        val old = WorkspaceCodec.decode(snapshot)
        assertEquals("Стратегія", old.challenges.single().response)
        assertEquals(old, WorkspaceBackup.read(file.byteInputStream()))
        assertEquals(old, WorkspaceBackup.read(export(old).byteInputStream()))
        val draft = JournalDraft.decode("""{"entry":$entryJson,"iconChanges":{}}""")
        assertEquals(old.entry, draft.entry)
        assertEquals(JournalSyntax.LEGACY, old.entry.syntaxVersion)
        assertNull(old.entry.blockIds)
        assertNull(journalSections(old.entry.markdown, old.entry.syntaxVersion).single().type)
        assertEquals("plain", parseJournal(old.entry.markdown, old.entry.syntaxVersion).single().type.id)
        assertEquals(0, old.edit("d: огляд").entry.syntaxVersion)
        val structured = old.saveJournalEntry(old.entry.copy(syntaxVersion = 1))
        assertEquals("observation", structured.entry.savedBlocks().single().block.type.id)
        assertEquals(old.entry, structured.entry.copy(blockIds = null, syntaxVersion = 0))
        assertEquals(listOf("огляд", "стан"), structured.entry.allTags())
        assertEquals(structured.ids, structured.deleteChallenge("c").ids)
    }

    @Test
    fun draftReopensAndReconcilesAgainstCommittedBlocks() {
        val draft = JournalDraft(saved.entry.copy(markdown = "q: далі?\n" + event.markdown), mapOf("стан" to "⭐"))
        val restored = JournalDraft.decode(draft.encode())
        assertEquals(draft.copy(entry = draft.entry.copy(blockIds = null)), restored)
        assertEquals(saved.ids, saved.saveJournalEntry(restored.entry).ids.drop(1))
    }

    @Test
    fun backupAndSnapshotRetainIdentitiesAndMarkdownExportUsesOnlySource() {
        val text = "Факт:\r\n- #стан\r\n***\r\n\\f: 🔬  \r\n"
        val workspace = saved.edit(text)
        val file = export(workspace)
        val restored = WorkspaceBackup.read(file.byteInputStream())
        assertEquals(workspace, restored)
        assertEquals(workspace, WorkspaceCodec.decode(WorkspaceCodec.encode(restored)))
        val markdown = restored.exportJournalEntry(restored.entry)
        assertTrue(text in markdown)
        assertTrue(workspace.ids.none { it in markdown })
        for (bad in listOf(
            file.replace(workspace.ids.first(), workspace.ids.last()),
            file.replace("\"syntaxVersion\":1", "\"syntaxVersion\":999"),
            file.replace("\"version\":10", "\"version\":1"),
            file.replace("\"blockIds\":[", "\"blockIds\":[\"extra\","),
        )) {
            assertNotEquals(file, bad)
            assertThrows(IllegalArgumentException::class.java) { WorkspaceBackup.read(bad.byteInputStream()) }
        }
    }
}
