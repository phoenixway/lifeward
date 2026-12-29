package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class JournalDomainTest {
    private val patient = ClinicalCase("case", "Ліра", "")
    private val owner = ClinicalChallenge("c", patient.id, "Гемодинаміка", Horizon.HOUR, 0, 1, 1,
        situationModel = "Початковий стан", response = "Спостерігати")
    private val entry = JournalEntry("e", patient.id, 2, "", """
        Факт:
        ЧСС 150
        ЧДР 25
        Активність підвищилася.

        Інтерпретація:
        Попередня модель потребує перегляду.

        Рішення:
        Поки зберегти поточну стратегію.

        Захід:
        Повторно оцінити стан.
    """.trimIndent(), tags = listOf("огляд"), syntaxVersion = JournalSyntax.CURRENT)
    private val data = Workspace(cases = listOf(patient), challenges = listOf(owner), activeCaseId = patient.id)
        .saveJournalEntry(entry)
    private val saved = data.journalEntries.single()
    private val sources = saved.savedBlocks().map { saved.snapshot(it) }
    private val model = owner.subject(SubjectKind.MODEL)
    private val strategy = owner.subject(SubjectKind.STRATEGY)
    private val plan = data.createAction(owner, sources.last().content, sources.takeLast(1))
    private val action = plan.actions.single()
    private fun export(ws: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(ws, it)
        it.toString("UTF-8")
    }
    private fun restore(ws: Workspace): Workspace {
        val next = WorkspaceBackup.read(export(ws).byteInputStream())
        assertEquals(ws, next)
        return WorkspaceCodec.decode(WorkspaceCodec.encode(next)).also { assertEquals(ws, it) }
    }
    private fun reject(operation: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { operation() }

    @Test fun liraBoardJournalAndBack() {
        val linked = data.attach(owner.subject(), sources.take(1))
        val changed = linked.document(model, sources.take(2)).copy(text = "Після перегляду").commit(linked, false, 10)
        assertEquals(listOf(owner.situationModel, "Після перегляду"), changed.domain.versions.map { it.body })
        assertNull(changed.domain.versions.first().changedAt)
        val checked = changed.document(strategy, listOf(sources[2])).commit(changed, true, 20)
        assertEquals(owner.response, checked.body(strategy))
        assertEquals(1, checked.domain.versions.count { it.subject == strategy })
        assertEquals(20L, checked.domain.reviews.single().reviewedAt)
        val planned = checked.createAction(checked.challenges.single(), sources.last().content, sources.takeLast(1))
        val done = planned.register(planned.actions.single(), now = 30)
        val event = DomainIndex(done).projected(patient.id).single()
        val draft = JournalDraft.fromBoard(patient.id, null, event)
        val outcome = draft.type(draft.entry.markdown + "Без змін\nЩе один рядок")
        val restored = restore(JournalDraft.decode(outcome.encode()).commit(done, false))
        val index = JournalIndex(restored)
        val result = restored.journalEntries.last()
        val link = index.subjects.byEntry.getValue(result.id).single()
        assertEquals(result.blockIds!!.first(), link.quote.ref.blockId)
        assertEquals(event.subject, link.subject)
        assertEquals(Relation.OUTCOME.id, link.relation)
        val target = restored.actions.single().subject(patient.id)
        assertEquals(sources.last(), index.subjects.bySubject.getValue(target).single().quote)
        assertEquals(2, index.subjects.bySubject.getValue(model).size)
        assertEquals(saved, restored.journalEntries.first())
        assertEquals(owner.status, restored.challenges.single().status)
    }

    @Test fun cancelledPlanAndBoardDraft() {
        val cancelled = restore(plan.cancelPlan(action))
        assertTrue(cancelled.domain.executions.isEmpty())
        reject { cancelled.register(cancelled.actions.single()) }
        val open = cancelled.reopen(cancelled.actions.single())
        val draft = JournalDraft.fromBoard(patient.id, action, null).type("Спостереження")
        val linked = restore(draft.commit(open, false))
        assertEquals(action.subject(patient.id), linked.domain.materials.last().subject)
        assertFalse(linked.actions.single().done)
    }

    @Test fun retrospectiveJournalIsSingleEvidence() {
        val ws = plan.saveJournalEntry(entry.copy(id = "journal", markdown = "Виконано: Огляд о 14:20"))
        val journal = ws.journalEntries.last()
        val evidence = listOf(journal.snapshot(journal.savedBlocks().single()))
        val done = restore(ws.register(action, evidence, now = 100, occurredAt = 50))
        assertTrue(done.actions.single().done)
        assertEquals(ws.journalEntries, done.journalEntries)
        assertTrue(DomainIndex(done).projected(patient.id).isEmpty())
        assertEquals(50L, done.domain.executions.single().occurredAt)
        reject { done.register(action, evidence) }
        val reopened = done.reopen(done.actions.single())
        reject { reopened.register(action, evidence) }
        val deleted = restore(done.deleteJournalEntry(patient.id, journal.id))
        assertEquals(1, DomainIndex(deleted).projected(patient.id).size)
    }

    @Test fun creationAssociationAndExplicitReuse() {
        val pair = data.createChallenge(patient.id, "Дихання", Horizon.DAY, sources.take(2))
            .createChallenge(patient.id, "Температура", Horizon.HOUR, sources.take(1))
        val linked = pair.attach(owner.subject(), sources.take(1))
        assertEquals(3, DomainIndex(linked).byBlock.getValue(sources.first().ref).size)
        assertEquals(linked, linked.attach(owner.subject(), sources.take(1)))
        reject { plan.createAction(owner, "Дубль", sources.takeLast(1)) }
        val another = plan.createAction(owner, "Повтор", sources.takeLast(1), true)
        val plain = another.saveJournalEntry(entry.copy(id = "plain", markdown = "Текст"))
        val e = plain.journalEntries.last()
        val text = listOf(e.snapshot(e.savedBlocks().single()))
        val added = plain.createAction(owner, "За текстом", text).attach(action.subject(patient.id), text)
        assertEquals(3, restore(added).actions.size)
        val foreign = added.addCase("Б", "")
        reject { foreign.attach(action.subject(foreign.activeCaseId!!), text) }
        reject { foreign.createChallenge(foreign.activeCaseId!!, "Чужий", Horizon.HOUR, text) }
        assertEquals(added.domain, foreign.domain)
    }

    @Test fun reviewDraftConflictAndConcurrentNewObservations() {
        val draft = data.document(model, sources.take(2)).copy(text = "Нова")
        assertEquals(draft, draftJson.fromJson(draftJson.toJson(draft), DocumentDraft::class.java))
        assertTrue(data.domain.versions.isEmpty())
        val extra = data.saveJournalEntry(entry.copy(id = "new"))
        val savedModel = draft.commit(extra, false)
        assertEquals(2, savedModel.domain.materials.size)
        reject { draft.commit(savedModel, false) }
        reject { draft.commit(data.saveJournalEntry(entry.copy(markdown = "Інше")), false) }
        reject { draft.commit(data.deleteChallenge(owner.id), false) }
        val updated = savedModel.document(strategy, sources).copy(text = "Нова стратегія").commit(savedModel, false)
        val reviewed = updated.document(strategy, sources.take(1))
        val checked = reviewed.commit(updated, true)
        reject { reviewed.commit(checked, true) }
        assertEquals(updated.domain.versions, checked.domain.versions)
        val caseModel = checked.document(patient.modelSubject(), sources).copy(text = "Кейс").commit(checked, false)
        assertEquals("Кейс", restore(caseModel).activeCase!!.situationModel)
    }

    @Test fun correctionsAndMultipleOutcomesRemainOnTheirOriginalEvent() {
        val first = plan.register(action, now = 80, occurredAt = null)
        val event = first.domain.executions.single()
        assertNull(event.occurredAt)
        val reopened = first.reopen(first.actions.single()).editAction(action.id) { it.copy(title = "Уточнено") }
        val next = reopened.register(reopened.actions.single(), now = 90)
        val second = next.domain.executions.last()
        val linked = next.attach(event.subject, sources.take(2), Relation.OUTCOME)
            .attach(second.subject, sources.take(1), Relation.OUTCOME)
        val corrected = linked.correct(event, 40, now = 120)
        val old = corrected.domain.executions.first()
        assertEquals(action.title, old.title)
        assertNull(old.corrections.single().previous)
        val voided = restore(corrected.correct(old, void = true))
        assertTrue(voided.actions.single().done)
        assertEquals(listOf(second), DomainIndex(voided).projected(patient.id))
        assertEquals(2, DomainIndex(voided).bySubject.getValue(event.subject).size)
        val undone = voided.correct(second, void = true)
        assertFalse(undone.actions.single().done)
        assertEquals(JournalDomain(), restore(undone.deleteAction(action.id)).domain)
        assertEquals(JournalDomain(), restore(undone.deleteChallenge(owner.id)).domain)
    }

    @Test fun historicalMaterialDoesNotFollowReplacements() {
        val changed = restore(plan.saveJournalEntry(entry.copy(markdown = "Захід: Інший")))
        assertEquals(action, changed.actions.single())
        assertEquals(LostBlock.AMBIGUOUS, changed.domain.materials.single().quote.lost)
        val kept = restore(plan.deleteJournalEntry(patient.id, saved.id, true))
        assertEquals(LostBlock.ENTRY_DELETED, kept.domain.materials.single().quote.lost)
        assertTrue(plan.deleteJournalEntry(patient.id, saved.id).domain.materials.isEmpty())
    }

    @Test fun cleanupCanResumeAndRepeat() {
        val after = data.deleteJournalEntry(patient.id, saved.id)
        val task = DraftCleanup.between(data, after)!!
        val restored = draftJson.fromJson(draftJson.toJson(task), DraftCleanup::class.java)
        val reply = JournalDraft.continuation(sources, Continuations.reply).type("Моя відповідь")
        val key = "entry/case/reply"
        val cleaned = restored.clean(key, reply.encode())!!
        assertEquals(cleaned, restored.clean(key, cleaned))
        assertFalse(cleaned.contains("ЧСС 150"))
        assertEquals("Моя відповідь", JournalDraft.decode(cleaned).entry.markdown)
        val doc = data.document(model, sources)
        val value = restored.clean(model.draftKey(), draftJson.toJson(doc))!!
        assertFalse(value.contains("ЧСС 150"))
        assertFalse(draftJson.fromJson(value, DocumentDraft::class.java).current(after))
        assertNull(DraftCleanup.between(null, data)!!.clean(key, reply.encode()))
    }

    @Test fun oldDoneHasNoInventedTimeAndV4RestoresJournalGraph() {
        val legacy = data.addAction(owner.id, "Старий")
        val done = legacy.editAction(legacy.actions.single().id) { it.copy(done = true) }
            .connect(listOf(LinkRequest(sources[1], sources.first(), Relation.INTERPRETS)))
        val v4 = export(done).replace("\"version\":10", "\"version\":4")
            .replace("\"domain\":{\"materials\":[],\"executions\":[],\"versions\":[],\"reviews\":[],\"effects\":[]},", "")
        assertFalse("\"domain\"" in v4)
        assertEquals(done, WorkspaceBackup.read(v4.byteInputStream()))
        assertTrue(done.domain.executions.isEmpty())
        reject { WorkspaceBackup.read(export(plan).replace("\"version\":10", "\"version\":4").byteInputStream()) }
    }

    @Test fun failureCannotPublishPartialOperation() {
        var committed = data
        val original = committed
        assertThrows(java.io.IOException::class.java) {
            val next = committed.createAction(owner, "Захід", sources)
            WorkspaceBackup.write(next, object : java.io.OutputStream() {
                override fun write(value: Int) { throw java.io.IOException() }
            })
            committed = next
        }
        assertSame(original, committed)
        reject { data.createAction(owner, "Не зберегти", sources + sources.first().copy(content = "Підміна")) }
        assertTrue(data.actions.isEmpty())
        assertTrue(data.domain.materials.isEmpty())
    }

    @Test fun largeSourceSetUsesReverseIndex() {
        val many = data.saveJournalEntry(entry.copy(id = "many", markdown = (1..2500).joinToString("\n") { "ф: $it" }))
        val e = many.journalEntries.last()
        val linked = many.attach(owner.subject(), e.savedBlocks().map { e.snapshot(it) })
        assertEquals(2500, DomainIndex(linked).bySubject.getValue(owner.subject()).size)
    }
}
