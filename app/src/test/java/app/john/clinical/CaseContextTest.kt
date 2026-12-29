package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class CaseContextTest {
    private val base = Workspace(cases = listOf(ClinicalCase("a","Ліра",""),ClinicalCase("b","Бета","")))
    private fun entry(id: String, text: String, owner: String = "a") =
        JournalEntry(id,owner,10,"",text,syntaxVersion = JournalSyntax.CURRENT)
    private fun Workspace.mark() = markContext(this,"a",caseContext("a"),100)
    private fun Workspace.quote(id: String) = journalEntries.single { it.id == id }.let { it.snapshot(it.savedBlocks().single()) }
    private fun export(w: Workspace) = ByteArrayOutputStream().use { WorkspaceBackup.write(w,it); it.toString("UTF-8") }

    @Test fun lateEditRemovalAndIsolation() {
        val old = base.saveJournalEntry(entry("1","A"),markForReview = true).mark()
        val next = old.saveJournalEntry(entry("1","B")).saveJournalEntry(entry("2","C"))
            .saveJournalEntry(entry("3","D","b"))
        val summary = next.caseContext("a")
        assertEquals(setOf("B","C"),summary.changes.map { it.body }.toSet())
        assertEquals("B",summary.pending.single().body)
        assertEquals(summary,next.caseContext("a"))
        assertTrue(next.mark().caseContext("a").changes.isEmpty())
        assertEquals(1,old.deleteJournalEntry("a","1").caseContext("a").removed)
        assertThrows(IllegalArgumentException::class.java) { next.markContext(old,"a",summary,200) }
    }

    @Test fun pausePersistsIndependentlyOfPlanAndMark() {
        val w = base.scheduleReview("a",null,500,null,now=1).pause("a",null,"  Повторити  ",3).mark()
        assertEquals(PauseNote("Повторити",3),w.cases.first().pauseNote)
        assertNull(w.cases.last().pauseNote)
        assertThrows(IllegalArgumentException::class.java) { w.pause("a",null,"X",4) }
        val clear = w.pause("a",w.cases.first().pauseNote,"",5)
        assertNull(clear.cases.first().pauseNote)
        assertEquals(500L,clear.cases.first().reviewAt)
        assertTrue(clear.checkpointReviews.isEmpty())
        assertEquals(w.cases.first().contextMark,clear.cases.first().contextMark)
    }

    @Test fun explicitAnswersAndHistoricalReasons() {
        val w = base.saveJournalEntry(entry("1","Факт: Текст"))
            .saveJournalEntry(entry("2","Питання: Що далі?"))
            .saveJournalEntry(entry("3","Рішення: Повторити"))
        assertEquals(1,w.caseContext("a").questions.size)
        val links = w.connect(listOf(LinkRequest(w.quote("3"),w.quote("2"),Relation.ANSWERS),
            LinkRequest(w.quote("3"),w.quote("1"),Relation.BASIS)))
        assertTrue(links.caseContext("a").questions.isEmpty())
        val edited = links.saveJournalEntry(entry("1","Факт: Нове"))
        assertTrue(edited.caseContext("a").decisions.single().detail.contains("Історична підстава · Текст"))
        assertEquals(1,links.deleteJournalEntry("a","3").caseContext("a").questions.size)
    }

    @Test fun observationsAndVoids() {
        val p = Parameter("X",ValueKind.DECIMAL,"u")
        val d = ObservationDraft("a",listOf(p.version),ObservationContext(5),
            mapOf(p.version + "/" + p.version to FieldInput(text="3")))
        val w = base.copy(catalog=ParameterCatalog().save(p)).mark().record(d,200)
        assertEquals(5L,w.caseContext("a").changes.single().at)
        val voided = w.mark().record(w.observations.sessions.single().correctDraft().copy(reason="Помилка"),300,void=true)
        assertTrue(voided.caseContext("a").readings.isEmpty())
        assertEquals("Реєстрацію скасовано",voided.caseContext("a").changes.single().label)
    }

    @Test fun backupAndCodec() {
        val w = base.saveJournalEntry(entry("1","A")).pause("a",null,"Тест",2).mark().updateSituation("a","Модель",400)
        for (copy in listOf(WorkspaceBackup.read(export(w).byteInputStream()),WorkspaceCodec.decode(WorkspaceCodec.encode(w)))) {
            assertEquals(w,copy)
            assertEquals("Модель",copy.caseContext("a").changes.single().body)
        }
        fun legacy(data: Workspace) = export(data).replace("\"version\":10","\"version\":9")
            .replace("\"pauseNote\":null,\"contextMark\":null,","")
        assertEquals(base,WorkspaceBackup.read(legacy(base).byteInputStream()))
        assertThrows(IllegalArgumentException::class.java) { WorkspaceBackup.read(legacy(w).byteInputStream()) }
    }
}
