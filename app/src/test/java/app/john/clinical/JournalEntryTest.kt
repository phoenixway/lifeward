package app.john.clinical

import app.john.clinical.data.WorkspaceCodec
import app.john.clinical.markdown.exportMarkdown
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class JournalEntryTest {
    @Test
    fun tagsSurviveEditingAndCombineWithInlineTags() {
        val tagged = event.copy(tags = listOf("огляд"), markdown = "#Огляд і #новий-тег")
        val saved = data.saveJournalEntry(event).saveJournalEntry(tagged)
            .copy(journalTagIcons = mapOf("огляд" to "⭐"))
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(saved))
        assertEquals(listOf("огляд", "новий-тег"), restored.journalEntries.single().allTags())
        assertEquals(tagged.tags, restored.journalEntries.single().tags)
        assertEquals(saved.journalTagIcons, restored.journalTagIcons)
    }

    private val data = Workspace().addCase("Кейс", "").let {
        it.addChallenge(it.activeCase!!.id, "Виклик", Horizon.HOUR)
    }
    private val case = data.activeCase!!
    private val challenge = data.challenges.single()
    private val event = JournalEntry("event", case.id, 20, "", "**Проведено огляд**", challenge.id)
    private val general = JournalEntry("general", case.id, 10, "Запис", "Запис кейсу")

    @Test
    fun linkedEntryIsSharedAndSurvivesSnapshotRoundTrip() {
        val edited = event.copy(occurredAt = 5, title = "Огляд", markdown = "- Оновлений запис")
        val saved = data.saveJournalEntry(event).saveJournalEntry(general).saveJournalEntry(edited)
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(saved))

        assertEquals(2, restored.journalEntries.size)
        assertEquals(listOf(general, edited), restored.caseJournal(case.id))
        assertEquals(listOf(edited), restored.challengeJournal(challenge))
        assertEquals(listOf(general), restored.deleteJournalEntry(case.id, event.id).caseJournal(case.id))
        assertTrue(WorkspaceCodec.decode("""{"theme":"SYSTEM"}""").journalEntries.isEmpty())
    }

    @Test
    fun removedChallengeKeepsTheHistoricalEventInTheCase() {
        val saved = data.saveJournalEntry(event).deleteChallenge(challenge.id)
        val entry = saved.caseJournal(case.id).single()
        assertNull(entry.challengeId)
        assertEquals(challenge.title, saved.journalChallengeTitle(entry))
        assertEquals(event.markdown, entry.markdown)
        assertTrue(saved.challengeJournal(challenge).isEmpty())
    }

    @Test
    fun exportsIncludeLinkedEventOnceAndRespectCaseBoundaries() {
        val saved = data.saveJournalEntry(event).saveJournalEntry(general)
        val withAnotherCase = saved.addCase("Інший кейс", "")
        val anotherCase = withAnotherCase.activeCase!!
        assertTrue(withAnotherCase.caseJournal(anotherCase.id).isEmpty())
        assertEquals(withAnotherCase, withAnotherCase.saveJournalEntry(event.copy(id = "foreign", caseId = anotherCase.id)))
        assertEquals(saved, saved.saveJournalEntry(event.copy(id = "invalid", challengeId = "missing")))
        val caseExport = saved.exportMarkdown(case)
        val challengeExport = saved.exportMarkdown(challenge)
        assertEquals(1, caseExport.windowed(event.markdown.length).count { it == event.markdown })
        assertTrue(caseExport.contains(general.markdown))
        assertTrue(challengeExport.contains(event.markdown))
        assertFalse(challengeExport.contains(general.markdown))
    }
}
