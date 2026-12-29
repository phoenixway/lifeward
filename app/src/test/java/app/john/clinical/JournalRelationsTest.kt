package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.markdown.exportJournalEntry
import app.john.clinical.markdown.exportWithRelations
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class JournalRelationsTest {
    private val empty = Workspace(cases = listOf(ClinicalCase("l", "Ліра", ""), ClinicalCase("b", "Бета", "")))
    private fun entry(id: Int, text: String, case: String = "l") =
        JournalEntry("e$id", case, id * 1000L, "", text, syntaxVersion = JournalSyntax.CURRENT)
    private val lira = empty
        .saveJournalEntry(entry(1, "Факт: ЧСС 150\nФакт: ЧДР 25"))
        .saveJournalEntry(entry(2, "Інтерпретація: Активність підвищилася порівняно з попереднім оглядом."))
        .saveJournalEntry(entry(3, "Питання: Чи достатньо інформації для перегляду стратегії?"))
        .saveJournalEntry(entry(4, "Рішення: Поки залишаю стратегію без змін.\nЗахід: Повторити оцінку."))
        .saveJournalEntry(entry(5, "Виконано: Проведено повторний огляд.\nРезультат: Нових змін не виявлено."))
    private fun Workspace.event(id: Int) = journalEntries.single { it.id == "e$id" }
    private fun Workspace.quote(id: Int, order: Int = 0) = event(id).let { it.snapshot(it.savedBlocks()[order]) }
    private val pulse = lira.quote(1)
    private val breathing = lira.quote(1, 1)
    private val interpretation = lira.quote(2)
    private val question = lira.quote(3)
    private val decision = lira.quote(4)
    private val plan = lira.quote(4, 1)
    private val execution = lira.quote(5)
    private val result = lira.quote(5, 1)
    private val links = listOf(
        LinkRequest(interpretation, pulse, Relation.INTERPRETS),
        LinkRequest(interpretation, breathing, Relation.INTERPRETS),
        LinkRequest(decision, interpretation, Relation.BASIS),
        LinkRequest(decision, question, Relation.BASIS),
        LinkRequest(plan, decision, Relation.IMPLEMENTS),
        LinkRequest(execution, plan, Relation.EXECUTION),
        LinkRequest(result, execution, Relation.OUTCOME),
    )
    private fun export(data: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(data, it)
        it.toString("UTF-8")
    }
    private fun read(file: String) = WorkspaceBackup.read(file.byteInputStream())
    private fun restart(data: Workspace) = WorkspaceCodec.decode(WorkspaceCodec.encode(data))
    private fun invalid(body: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { body() } }

    @Test
    fun liraHistoryRestoresSevenLinksAndTheirOriginalEvidence() {
        val data = lira.connect(links)
        assertEquals(7, data.journalNetwork.links.size)
        assertEquals(8, data.journalNetwork.quotes.size)
        val restored = read(export(restart(data)))
        assertEquals(data, restored)
        val index = JournalIndex(restored)
        assertEquals("Інтерпретації", index.adjacent.getValue(pulse.ref).single().label)
        assertEquals("Спостереження за результатом", index.adjacent.getValue(result.ref).single().label)
        var seen = setOf(result.ref)
        repeat(5) { seen = index.expand(seen) }
        assertEquals(index.adjacent.keys, seen)
        assertEquals(8, seen.size)
        val changed = restored.saveJournalEntry(entry(1, "Факт: ЧСС 155\nФакт: ЧДР 25"))
        val current = JournalIndex(restart(changed))
        assertEquals(QuoteState.CHANGED, current.state("l", pulse))
        assertEquals("ЧСС 155", current.current("l", pulse.ref)?.content)
        assertEquals("ЧСС 150", current.adjacent.getValue(pulse.ref).single().here.content)
        assertEquals(data.journalNetwork, changed.journalNetwork)
    }

    @Test
    fun rejectsCrossCaseSelfAndDuplicateIncludingReverseSymmetric() {
        val data = lira.saveJournalEntry(entry(9, "Інший кейс", "b"))
        invalid { data.connect(listOf(LinkRequest(decision, data.quote(9), Relation.BASIS))) }
        invalid { data.connect(listOf(LinkRequest(pulse, pulse, Relation.RELATED))) }
        invalid { data.connect(links + links.first()) }
        for (relation in listOf(Relation.RELATED, Relation.CONTRADICTS)) {
            invalid { data.connect(listOf(LinkRequest(pulse, breathing, relation), LinkRequest(breathing, pulse, relation))) }
        }
        assertEquals(QuoteState.INVALID, JournalIndex(data).state("l", data.quote(9)))
        assertNull(JournalIndex(data).block("l", data.quote(9).ref))
    }

    @Test
    fun historicalCyclesRejectedAndAssociationsWithMultiplePathsTerminate() {
        val cycle = listOf(LinkRequest(pulse, breathing, Relation.REPLY),
            LinkRequest(breathing, decision, Relation.SUPERSEDES), LinkRequest(decision, pulse, Relation.REVISES))
        invalid { lira.connect(cycle) }
        val index = JournalIndex(lira.connect(cycle.map { it.copy(relation = Relation.RELATED) }))
        var seen = setOf(pulse.ref)
        repeat(20) { seen = index.expand(seen) }
        assertEquals(3, seen.size)
        assertEquals(2, index.adjacent.getValue(pulse.ref).size)
    }

    @Test
    fun sameEntryInsertionRetypeAndIdenticalRowsRetainTheAddress() {
        val data = lira.connect(links)
        val inserted = data.saveJournalEntry(entry(1, "перед\nф: ЧСС 150\nф: ЧДР 25"))
        assertEquals(1, JournalIndex(inserted).block("l", pulse.ref)?.order)
        val draft = JournalDraft(inserted.event(1).forEditing(), emptyMap())
        val edit = JournalEditing(draft.entry.markdown).retype(setOf(1), Continuations.type("decision"), 0)!!
        val changed = draft.apply(edit, inserted.event(1)).commit(inserted, false)
        assertEquals(QuoteState.CHANGED, JournalIndex(changed).state("l", pulse))
        val twins = data.saveJournalEntry(entry(8, "те саме\nте саме"))
        val first = twins.quote(8)
        val second = twins.quote(8, 1)
        assertNotEquals(first.ref, second.ref)
        val both = twins.connect(listOf(LinkRequest(second, first, Relation.REPLY)))
        val ambiguous = both.saveJournalEntry(entry(8, "те саме"))
        val old = JournalIndex(ambiguous).adjacent.getValue(first.ref).single().here
        assertEquals(QuoteState.AMBIGUOUS, JournalIndex(ambiguous).state("l", old))
        assertNull(JournalIndex(ambiguous).current("l", first.ref))
    }

    @Test
    fun deleteBlockSplitMergeManualRepairAndUnlink() {
        val data = lira.connect(links.take(1))
        val gone = data.saveJournalEntry(entry(1, "Факт: ЧДР 25"))
        val index = JournalIndex(gone)
        val old = index.adjacent.getValue(pulse.ref).single().here
        assertEquals(QuoteState.MISSING, index.state("l", old))
        val edge = gone.journalNetwork.links.single()
        val repaired = gone.connect(listOf(LinkRequest(interpretation, breathing, Relation.BASIS)), edge)
        assertEquals(edge.id, repaired.journalNetwork.links.single().id)
        assertEquals(2, repaired.journalNetwork.quotes.size)
        assertEquals(gone.journalEntries, repaired.unlink(repaired.journalNetwork.links.single()).journalEntries)
        assertEquals(JournalNetwork(), repaired.unlink(repaired.journalNetwork.links.single()).journalNetwork)
        val merged = data.saveJournalEntry(entry(1, "ф:\nЧСС 150\nЧДР 25"))
        assertNull(JournalIndex(merged).current("l", pulse.ref))
        val joined = merged.quote(1)
        val split = merged.connect(listOf(LinkRequest(decision, joined, Relation.BASIS)))
            .saveJournalEntry(entry(1, "ЧСС 150\nЧДР 25"))
        assertNull(JournalIndex(split).current("l", joined.ref))
        assertEquals(split, read(export(split)))
    }

    @Test
    fun deletingEntryPurgesQuotesUnlessExplicitlyRetained() {
        val data = lira.connect(links)
        val purge = data.deleteJournalEntry("l", "e1")
        assertFalse("ЧСС 150" in export(purge))
        assertEquals(5, purge.journalNetwork.links.size)
        val kept = data.deleteJournalEntry("l", "e1", true)
        assertEquals(kept, read(export(kept)))
        assertEquals(QuoteState.DELETED, JournalIndex(kept).state("l", pulse))
        assertFalse("ЧСС 150" in kept.exportJournalEntry(kept.event(2)))
        val marked = kept.exportWithRelations(kept.event(2))
        assertTrue("ЧСС 150" in marked && "Запис видалено" in marked)
        assertFalse(pulse.ref.blockId in marked)
    }

    @Test
    fun plainReplyDraftNeverCommitsAnEmptyOrUnselectedAnswer() {
        val data = lira.saveJournalEntry(entry(6, "звичайний текст"))
        val draft = JournalDraft.continuation(listOf(data.quote(6)), Continuations.reply)
        assertFalse(draft.canSave())
        invalid { draft.commit(data, false) }
        assertTrue(data.journalNetwork.links.isEmpty())
        val answer = JournalDraft.decode(draft.type("відповідь").encode())
        assertEquals(draft.reply?.sources, answer.reply?.sources)
        val saved = answer.commit(data, false)
        assertEquals("reply_to", saved.journalNetwork.links.single().relation)
        assertFalse(saved.journalEntries.last().needsReview)
        val ambiguous = answer.type("нова\nінша")
        assertFalse(ambiguous.canSave())
        assertTrue(ambiguous.selectReplyBlock(1).canSave())
        assertTrue(draft.copy(reply = null, explicitIds = null).entry.markdown.isBlank())
    }

    @Test
    fun recommendationsAndTargetSurviveRestartsInsertionAndSourceEdits() {
        val options = Continuations.forTypes(listOf("observation"))
        val suggestion = options.single { it.relation == Relation.INTERPRETS }
        val draft = JournalDraft.continuation(listOf(pulse, breathing), suggestion)
        assertFalse(draft.canSave())
        assertEquals("Інтерпретація: ", draft.entry.markdown)
        val answer = draft.type(draft.entry.markdown + "Активність змінилася")
        val expanded = answer.type("початок\n" + answer.entry.markdown + "\nінші дані")
        val restored = JournalDraft.decode(expanded.encode())
        assertEquals(expanded, restored)
        assertEquals(1, restored.replyOrder())
        val data = lira.saveJournalEntry(entry(1, "Факт: ЧСС 157\nФакт: ЧДР 25"))
        val saved = restored.commit(data, false)
        val index = JournalIndex(saved)
        val response = saved.journalEntries.last().savedBlocks()
        val ref = BlockRef(restored.entry.id, response[1].id)
        assertEquals(2, index.adjacent.getValue(ref).size)
        assertTrue(saved.journalNetwork.links.all { it.relation == "interprets" })
        assertEquals(QuoteState.CHANGED, index.state("l", pulse))
        assertTrue("ЧСС 150" in export(saved))
        assertFalse("ЧСС 150" in restored.entry.markdown)
        invalid { restored.commit(saved, false) }
    }

    @Test
    fun mixedSourcesAndChangingOutputUseSafeRelations() {
        val option = Continuations.forTypes(listOf("question", "observation")).single { it.output.id == "decision" }
        val draft = JournalDraft.continuation(listOf(question, pulse), option)
        val answer = draft.type(draft.entry.markdown + "Поки спостерігати")
        val data = answer.commit(lira, false)
        assertEquals(listOf("based_on", "based_on"), data.journalNetwork.links.map { it.relation })
        val edit = JournalEditing(answer.entry.markdown).apply(Continuations.type("outcome"), 0)!!
        val changed = answer.apply(edit, null)
        assertTrue(changed.reply!!.sources.all { it.relation == "related_to" })
        val gone = lira.deleteJournalEntry("l", "e1", true)
        val retained = answer.commit(gone, false)
        assertEquals(retained, read(export(retained)))
    }

    @Test
    fun previousV3AndCorruptedLinks() {
        val previous = export(lira).replace("\"version\":10", "\"version\":3")
            .replace(",\"journalNetwork\":{\"quotes\":{},\"links\":[]}", "")
        assertFalse("journalNetwork" in previous)
        assertEquals(lira, read(previous))
        val data = lira.connect(links)
        val file = export(data)
        val edge = data.journalNetwork.links.first()
        for (bad in listOf(
            file.replace("\"source\":\"${edge.source}\"", "\"source\":\"absent\""),
            file.replace("\"relation\":\"interprets\"", "\"relation\":\"alien\""),
            file.replace("\"version\":10", "\"version\":3"),
            file.replace("\"blockId\":\"${pulse.ref.blockId}\"", "\"blockId\":\"unknown\""),
        )) {
            assertNotEquals(file, bad)
            invalid { read(bad) }
        }
    }

    @Test
    fun thousandsOfBlocksAreAddressableEvenWhenHiddenByFilter() {
        val data = lira.saveJournalEntry(entry(10, (0..2999).joinToString("\n") { "ф: рядок $it" }))
        val event = data.event(10)
        val blocks = event.savedBlocks()
        val linked = data.connect(blocks.map { LinkRequest(decision, event.snapshot(it), Relation.BASIS) })
        assertNull(JournalFilter(setOf("question")).fragments(event))
        val index = JournalIndex(linked)
        assertEquals(3000, index.adjacent.getValue(decision.ref).size)
        assertEquals(2999, index.block("l", event.snapshot(blocks.last()).ref)?.order)
        assertEquals(3001, linked.journalNetwork.quotes.size)
    }
}
