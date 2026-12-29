package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ReasoningTest {
    private fun entry(id: String, text: String, owner: String = "a") =
        JournalEntry(id,owner,10,"",text,syntaxVersion = JournalSyntax.CURRENT)
    private val base = Workspace(cases = listOf(ClinicalCase("a","Ліра",""),ClinicalCase("b","Б","")))
        .saveJournalEntry(entry("1","Факт: Спостереження"))
        .saveJournalEntry(entry("2","Факт: Нові дані"))
        .saveJournalEntry(entry("3","Рішення: Повторити огляд"))
        .saveJournalEntry(entry("4","Факт: Інший кейс","b"))
        .reasonNote("a","Версія А").reasonNote("a","Версія Б")
    private fun Workspace.view() = Reasoning(JournalIndex(this),"a")
    private fun Workspace.q(id: String) = journalEntries.single { it.id == id }.let { it.snapshot(it.savedBlocks().single()) }
    private val a = base.view().hypotheses.first()
    private val b = base.view().hypotheses.last()
    private fun Workspace.finish(vararg sources: BlockSnapshot): Workspace {
        val draft = JournalDraft.continuation(sources.toList(),Continuation("Висновок",
            Continuations.type("conclusion"),if (sources.size == 1) Relation.SUPERSEDES else Relation.REVISES))
        return draft.type(draft.entry.markdown + "Уточнено").commit(this,false)
    }
    @Test fun sameEvidenceDifferentHypotheses() {
        val r = base.linkEvidence(a,base.q("1"),true).linkEvidence(b,base.q("1"),false).view()
        assertEquals(listOf(base.q("1")),r.evidence(a,true))
        assertEquals(listOf(base.q("1")),r.evidence(b,false))
        assertEquals(2,r.hypotheses.size)
        assertTrue(r.evidence(b,true).isEmpty())
    }
    @Test fun rejectForeignStaleAndDuplicate() {
        val source = base.q("1")
        val next = base.linkEvidence(a,source,false)
        assertThrows(IllegalArgumentException::class.java) { next.linkEvidence(a,source,false) }
        assertThrows(IllegalArgumentException::class.java) { base.linkEvidence(a,base.q("4"),true) }
        assertThrows(IllegalArgumentException::class.java) { base.linkEvidence(a,source.copy(content="X"),true) }
        assertThrows(IllegalArgumentException::class.java) { base.linkEvidence(a,a,true) }
        assertThrows(IllegalArgumentException::class.java) { base.reasonNote("a","X\nФакт: Y") }
    }
    @Test fun resolutionBelongsOnlyToPair() {
        val w = base.linkEvidence(a,base.q("1"),false).linkEvidence(a,base.q("2"),false)
            .finish(a,base.q("1"))
        assertEquals(1,w.view().tensions.count { it.resolution != null })
        assertNull(w.view().closedBy(a))
        val edited = w.saveJournalEntry(entry("1","Факт: Виправлення"))
        assertTrue(edited.view().tensions.any { it.stale })
        assertTrue(edited.view().tensions.all { it.resolution == null })
        assertNull(w.deleteJournalEntry("a","1").view().closedBy(a))
        assertNotNull(w.finish(a).view().closedBy(a))
    }
    @Test fun scenariosAndBackup() {
        val w = base.reasonNote("a","Отримано відповідь","Переглянути",base.q("3"))
            .reasonNote("a","Зміна","Перевірити")
        assertEquals(base.agenda(200),w.agenda(200))
        assertEquals(base.domain,w.domain)
        val closed = w.finish(w.view().scenarios.first())
        val bytes = ByteArrayOutputStream().also { WorkspaceBackup.write(closed,it) }
        val restored = WorkspaceBackup.read(bytes.toByteArray().inputStream())
        val r = restored.view()
        assertEquals(2,r.scenarios.size)
        assertEquals(1,r.scenarios.count { r.closedBy(it) == null })
        assertEquals(closed,restored)
    }
    @Test fun versionReviewAndSourceEdit() {
        val subject = base.cases.first().modelSubject()
        val w = base.document(subject,listOf(base.q("1"))).copy(text="Поточна модель").commit(base,false,20)
        val checked = w.document(subject,emptyList()).commit(w,true,30)
        assertEquals(30L,checked.view().documents.single().reviewed)
        val changed = checked.saveJournalEntry(entry("1","Факт: Інше"))
        assertEquals(1,changed.view().documents.single().changedSources.size)
        assertNull(checked.updateSituation("a","Змінено",40).view().documents.single().reviewed)
    }
}
