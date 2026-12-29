package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class BlockSelectionTest {
    private fun entry(id: String, text: String) = JournalEntry(id,"a",10,"",text,syntaxVersion = JournalSyntax.CURRENT)
    private val data = Workspace(cases = listOf(ClinicalCase("a","Ліра",""),ClinicalCase("b","Бета","")))
        .saveJournalEntry(entry("1","Факт: Перше\nФакт: Перше"))
        .saveJournalEntry(entry("2","Факт: Друге\nПитання: Далі?"))
        .saveJournalEntry(entry("3","Факт: Третє"))
    private val rows = data.journalEntries.map { e -> e.savedBlocks().map { e.snapshot(it) } }
    private val sources = rows.flatten().filter { it.type == "observation" }
    private val picks = sources.map { it.pick() }

    @Test fun partialWholeAndBack() {
        val group = picks.take(2)
        val partial = listOf(picks.first(),picks.last())
        val all = partial.toggleGroup(group)
        assertEquals(3,all.distinct().size)
        assertEquals(listOf(picks.last()),all.toggleGroup(group))
        assertEquals(4,picks.distinct().size)
    }

    @Test fun fourFactsThreeEntriesOneReply() {
        val selected = requireNotNull(JournalIndex(data).resolvePicks("a",picks))
        assertEquals(sources,selected)
        val option = Continuations.forTypes(selected.map { it.type }).single { it.relation == Relation.INTERPRETS }
        val d = JournalDraft.continuation(selected,option)
        val saved = JournalDraft.decode(d.type(d.entry.markdown + "Спільний висновок").encode()).commit(data,false)
        assertEquals(4,saved.journalEntries.size)
        assertEquals(4,saved.journalNetwork.links.size)
        assertEquals(1,saved.journalNetwork.links.map { it.source }.distinct().size)
        assertEquals(4,saved.journalNetwork.links.map { it.target }.distinct().size)
        assertEquals(saved,WorkspaceCodec.decode(WorkspaceCodec.encode(saved)))
    }

    @Test fun staleForeignDeletedOrDuplicated() {
        assertNull(JournalIndex(data).resolvePicks("b",picks))
        assertNull(JournalIndex(data).resolvePicks("a",picks + picks[0]))
        val changed = data.saveJournalEntry(entry("3","Факт: Виправлено"))
        assertNull(JournalIndex(changed).resolvePicks("a",picks))
        assertNull(JournalIndex(data.deleteJournalEntry("a","1")).resolvePicks("a",picks))
        assertThrows(IllegalArgumentException::class.java) { changed.markSelection("a",sources,true) }
    }

    @Test fun searchAndReviewPreserveIdentity() {
        val marked = data.markSelection("a",sources,true)
        val e = marked.journalEntries[1]
        assertEquals(listOf(0),e.matchingBlocks(JournalFilter(review=true),"друге"))
        assertNull(e.matchingBlocks(JournalFilter(review=true),"далі"))
        assertEquals(listOf(1),e.matchingBlocks(JournalFilter(),"ДАЛІ"))
        assertEquals(sources,JournalIndex(marked).resolvePicks("a",picks))
        assertEquals(data,marked.markSelection("a",sources,false))
    }

    @Test fun legacyTextSurvivesAddressing() {
        val e = JournalEntry("old","a",1,"","Факт: текст\nЗвичайний рядок")
        val saved = e.addressed()
        assertEquals(e,saved.copy(blockIds=null))
        val old = data.copy(journalEntries=listOf(saved))
        val q = saved.snapshot(saved.savedBlocks().first())
        assertEquals(listOf(q),JournalIndex(old).resolvePicks("a",listOf(q.pick())))
    }
}
