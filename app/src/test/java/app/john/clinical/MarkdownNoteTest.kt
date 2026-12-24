package app.john.clinical

import app.john.clinical.data.WorkspaceCodec
import app.john.clinical.markdown.exportMarkdown
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class MarkdownNoteTest {
    private val workspace = Workspace().addCase("Кейс", "Базові відомості").let {
        it.addChallenge(it.activeCase!!.id, "Виклик", Horizon.DAY)
    }.let {
        it.addAction(it.challenges.single().id, "Другий захід")
            .addAction(it.challenges.single().id, "Перший захід")
    }
    private val case = workspace.activeCase!!
    private val challenge = workspace.challenges.single()
    private val action = workspace.challengeActions(challenge.id).first()
    private val caseNote = MarkdownNote("case-note", NoteOwner(case.id), "Кейс", "**Загальна нотатка**")
    private val challengeNote = MarkdownNote(
        "challenge-note", NoteOwner(case.id, challenge.id), "Виклик", "## Спостереження\n\n- Запис",
    )
    private val actionNote = MarkdownNote(
        "action-note", NoteOwner(case.id, challenge.id, action.id), "Захід #1", "**Результат**\n\n- Деталь",
    )

    @Test
    fun oldSnapshotDefaultsToAnEmptyListAndNotesRoundTripWithTheirOwners() {
        val oldPayload = """{"cases":[],"challenges":[],"actions":[],"theme":"SYSTEM"}"""
        assertTrue(WorkspaceCodec.decode(oldPayload).notes.isEmpty())

        val saved = workspace.saveNote(caseNote).saveNote(challengeNote).saveNote(actionNote)
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(saved))
        assertEquals(saved, restored)
        assertEquals(listOf(caseNote), restored.notesFor(caseNote.owner))
        assertEquals(listOf(challengeNote), restored.notesFor(challengeNote.owner))
        assertEquals(listOf(actionNote), restored.notesFor(actionNote.owner))
    }

    @Test
    fun editsPreserveOrderAndDeletesStayWithinTheOwner() {
        val second = actionNote.copy(id = "another-action-note", title = "Інша нотатка")
        val updated = actionNote.copy(markdown = "  **Оновлено**  \n")
        val saved = workspace.saveNote(caseNote).saveNote(challengeNote).saveNote(actionNote).saveNote(second)
            .saveNote(updated).saveNote(updated)
        assertEquals(listOf(updated, second), saved.notesFor(actionNote.owner))
        assertEquals(saved, saved.deleteNote(caseNote.owner, updated.id))
        assertEquals(listOf(second), saved.deleteNote(updated.owner, updated.id).notesFor(updated.owner))
        assertEquals(listOf(caseNote, challengeNote), saved.deleteAction(action.id).notes)
        assertEquals(listOf(caseNote), saved.deleteChallenge(challenge.id).notes)
        assertEquals(saved.notes, saved.archiveCase(case.id).notes)
        assertEquals(saved, saved.saveNote(updated.copy(owner = updated.owner.copy(challengeId = "missing"))))
    }

    @Test
    fun exportsIncludeNotesAtTheirOwnLevelAndKeepTheChecklist() {
        val saved = workspace.saveNote(caseNote).saveNote(challengeNote).saveNote(actionNote)
        val caseExport = saved.exportMarkdown(case)
        val challengeExport = saved.exportMarkdown(challenge)
        assertTrue(caseExport.contains("**Загальна нотатка**"))
        assertFalse(challengeExport.contains("**Загальна нотатка**"))
        for (export in listOf(caseExport, challengeExport)) {
            assertTrue(export.contains(challengeNote.markdown))
            assertTrue(export.contains("- [ ] Перший захід\n\n  **Захід \\#1**\n\n  **Результат**\n\n  - Деталь\n\n- [ ] Другий захід"))
        }
    }
}
