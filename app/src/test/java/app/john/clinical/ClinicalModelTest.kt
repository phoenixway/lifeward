package app.john.clinical

import app.john.clinical.data.WorkspaceCodec
import app.john.clinical.markdown.exportMarkdown
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class ClinicalModelTest {
    @Test
    fun restoringArchivedCaseRecoversReviewingStatus() {
        val archived = singleCase.updateCaseStatus(caseId, CaseStatus.REVIEWING).archiveCase(caseId, 123L)
        val loaded = WorkspaceCodec.decode(WorkspaceCodec.encode(archived))
        assertEquals("Архівовано", loaded.cases.single().statusLabel)
        assertEquals("На розгляді", loaded.restoreCase(caseId).activeCase!!.statusLabel)
    }

    @Test
    fun situationBelongsToOneCaseAndSurvivesExportAndReload() {
        val data = singleCase.addCase("Б", "").updateSituation(caseId, "**Стан**")
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(data))
        assertNull(restored.activeCase!!.situationModel)
        val case = restored.cases.first { it.id == caseId }
        assertEquals("**Стан**", case.situationModel)
        assertTrue(restored.exportMarkdown(case).contains("## Модель ситуації"))
        assertNull(restored.updateSituation(caseId, "").selectCase(caseId).activeCase!!.situationModel)
    }

    private val time = 1_800_000_000_000L
    private val singleCase = Workspace().addCase("Пацієнт A", "Базові відомості")
    private val caseId = singleCase.activeCase!!.id

    @Test
    fun independentCasesRememberLastSelectionAndArchive() {
        val otherCase = singleCase.addCase("Пацієнт Б", "")
        val otherId = otherCase.activeCase!!.id
        var data = otherCase.addChallenge(caseId, "Дихання", Horizon.HOUR, time)
        data = data.addChallenge(otherId, "Температура", Horizon.DAY, time)
        assertEquals(listOf("Дихання"), data.caseChallenges(caseId).map { it.title })
        assertEquals(listOf("Температура"), data.caseChallenges(otherId).map { it.title })
        val selected = data.selectCase(caseId).archiveCase(caseId, time)
        assertEquals(otherId, selected.activeCaseId)
        assertEquals(otherId, selected.selectCase(caseId).activeCaseId)
        assertEquals(caseId, selected.restoreCase(caseId).activeCaseId)
    }

    @Test
    fun reordersWithinHorizonAndMovesToEndOfDestination() {
        var data = singleCase.addChallenge(caseId, "A", Horizon.HOUR, time)
            .addChallenge(caseId, "B", Horizon.HOUR, time)
            .addChallenge(caseId, "C", Horizon.DAY, time)
        val (a, b) = data.caseChallenges(caseId)
        data = data.moveChallenge(b.id, -1, time)
        assertEquals(listOf("B", "A", "C"), data.caseChallenges(caseId).map { it.title })
        data = data.editChallenge(a.id, time + 1) { it.copy(title = "A1", horizon = Horizon.DAY) }
        assertEquals(listOf("B", "C", "A1"), data.caseChallenges(caseId).map { it.title })
        data = data.moveChallenge(a.id, -1, time)
        assertEquals(listOf("B", "A1", "C"), data.caseChallenges(caseId).map { it.title })
    }

    @Test
    fun dropMovesAcrossRowsAndPreservesOtherGroupsAndHiddenSlots() {
        var data = singleCase.addChallenge(caseId, "A", Horizon.HOUR, time)
            .addChallenge(caseId, "Відкладений", Horizon.HOUR, time)
            .addChallenge(caseId, "B", Horizon.HOUR, time)
            .addChallenge(caseId, "Негайний", Horizon.HOUR, time)
            .addChallenge(caseId, "C", Horizon.HOUR, time)
            .addChallenge(caseId, "День", Horizon.DAY, time)
        val byTitle = data.challenges.associateBy { it.title }
        val source = byTitle.getValue("A").id
        val destination = byTitle.getValue("C").id
        val deferred = byTitle.getValue("Відкладений").id
        val immediate = byTitle.getValue("Негайний").id
        data = data.editChallenge(deferred, time) { it.copy(deferredUntil = time + 60_000) }
            .editChallenge(immediate, time) { it.copy(immediate = true) }
        val moved = data.moveChallengeTo(source, destination, after = true, now = time)
        assertEquals(listOf("B", "Відкладений", "C", "Негайний", "A", "День"),
            moved.caseChallenges(caseId).map { it.title })
        assertEquals(data, moved.moveChallengeTo(source, byTitle.getValue("B").id, after = false, now = time))
        for (invalid in listOf(deferred, immediate, byTitle.getValue("День").id)) {
            assertEquals(data, data.moveChallengeTo(source, invalid, after = true, now = time))
        }
    }

    @Test
    fun deferralExpiryImmediatePriorityAndCompletedRestoration() {
        var data = singleCase.addChallenge(caseId, "Глікемія", Horizon.LATER, time)
        val item = data.challenges.single()
        data = data.editChallenge(item.id, time) { it.copy(deferredUntil = time + 60_000) }
        assertEquals(item.id, data.boardGroups(caseId, time).deferred.single().id)
        assertEquals(item.id, data.boardGroups(caseId, time + 60_000).horizons.getValue(Horizon.LATER).single().id)
        data = data.editChallenge(item.id, time) { it.copy(immediate = true) }
        assertEquals(item.id, data.boardGroups(caseId, time).immediate.single().id)
        assertNull(data.challenges.single().deferredUntil)
        data = data.editChallenge(item.id, time) { it.copy(status = Status.DONE) }
        assertTrue(data.boardGroups(caseId, time).immediate.isEmpty())
        assertEquals(item.id, data.boardGroups(caseId, time).done.single().id)
        data = data.editChallenge(item.id, time) { it.copy(status = Status.PENDING) }
        assertEquals(item.id, data.boardGroups(caseId, time).immediate.single().id)
    }

    @Test
    fun horizonFilterAppliesToImmediateDeferredAndCompletedChallenges() {
        var data = singleCase.addChallenge(caseId, "Негайний", Horizon.HOUR, time)
            .addChallenge(caseId, "На день", Horizon.DAY, time)
            .addChallenge(caseId, "Відкладений", Horizon.DAY, time)
            .addChallenge(caseId, "Завершений", Horizon.LATER, time)
        val (immediate, day, deferred, completed) = data.challenges
        data = data.editChallenge(immediate.id, time) { it.copy(immediate = true) }
            .editChallenge(day.id, time) { it.copy(status = Status.NEEDS_PLANNING) }
            .editChallenge(deferred.id, time) { it.copy(deferredUntil = time + 60_000) }
            .editChallenge(completed.id, time) { it.copy(status = Status.DONE) }
        val all = data.boardGroups(caseId, time)
        assertEquals(immediate.id, all.immediate.single().id)
        assertEquals(completed.id, all.done.single().id)

        val group = data.boardGroups(caseId, time, Horizon.DAY)
        assertTrue(group.immediate.isEmpty())
        assertTrue(group.done.isEmpty())
        assertEquals(day.id, group.horizons.getValue(Horizon.DAY).single().id)
        assertEquals(deferred.id, group.deferred.single().id)
        assertEquals(Status.NEEDS_PLANNING, group.horizons.getValue(Horizon.DAY).single().status)
        assertEquals(data, WorkspaceCodec.decode(WorkspaceCodec.encode(data)))
    }

    @Test
    fun actionsHaveIndependentCompletionAndAreRemovedWithChallenge() {
        var data = singleCase.addChallenge(caseId, "Температура", Horizon.DAY, time)
        val challenge = data.challenges.single()
        data = data.addAction(challenge.id, "Заходи A").addAction(challenge.id, "Заходи Б")
        val (first, second) = data.challengeActions(challenge.id)
        data = data.moveAction(second.id, -1)
            .editAction(second.id) { it.copy(done = true, title = "Оновлено", note = "Примітка") }
            .editAction(first.id) { it.copy(done = true) }
        assertEquals(listOf(second.id, first.id), data.challengeActions(challenge.id).map { it.id })
        assertTrue(data.actions.all { it.done })
        assertEquals(Status.NEEDS_PLANNING, data.challenges.single().status)
        data = data.deleteAction(first.id)
        assertEquals(1, data.actions.size)
        val deleted = data.deleteChallenge(challenge.id)
        assertTrue(deleted.challenges.isEmpty())
        assertTrue(deleted.actions.isEmpty())
        assertEquals(caseId, deleted.activeCaseId)
    }

    @Test
    fun newActionsAppearFirstAndCanBeDroppedByIdWithinTheChallenge() {
        var data = singleCase.addChallenge(caseId, "Виклик A", Horizon.HOUR, time)
            .addChallenge(caseId, "Виклик Б", Horizon.HOUR, time)
        val (challenge, other) = data.challenges
        data = data.addAction(challenge.id, "A").addAction(challenge.id, "Б").addAction(challenge.id, "В")
            .addAction(other.id, "Інший")

        val ordered = data.challengeActions(challenge.id)
        assertEquals(listOf("В", "Б", "A"), ordered.map { it.title })
        val (first, middle, last) = ordered
        val moved = data.moveActionTo(first.id, last.id, after = true)
        assertEquals(listOf(middle.id, last.id, first.id), moved.challengeActions(challenge.id).map { it.id })
        assertEquals(data, moved.moveActionTo(first.id, middle.id, after = false))
        assertEquals(moved, moved.moveActionTo(first.id, data.challengeActions(other.id).single().id, after = false))
        assertEquals(moved, WorkspaceCodec.decode(WorkspaceCodec.encode(moved)))
    }

    @Test
    fun snapshotRoundTripAndMarkdownPreserveClinicalContext() {
        var data = singleCase.addChallenge(caseId, "Напрям #1", Horizon.DAY, time)
        val item = data.challenges.single()
        data = data.editChallenge(item.id, time + 1) {
            it.copy(response = "## План\n\n**Запис**", status = Status.MONITORING, reviewAt = time)
        }.addAction(item.id, "Захід")
        data = data.editAction(data.actions.single().id) { it.copy(done = true, note = "Далі") }.copy(theme = ThemeMode.DARK)
        assertEquals(data, WorkspaceCodec.decode(WorkspaceCodec.encode(data)))
        val export = data.exportMarkdown(data.activeCase!!, time)
        assertTrue(export.contains("### Напрям \\#1"))
        assertTrue(export.contains("**Запис**"))
        assertTrue(export.contains("- [x] Захід"))
        assertTrue(export.contains("Спостереження"))
        assertTrue(export.contains("2027-"))
    }

    @Test
    fun standaloneMarkdownExportsOnlySelectedChallengeAndCurrentDraft() {
        var data = singleCase.addChallenge(caseId, "Обраний", Horizon.HOUR, time)
            .addChallenge(caseId, "Інший виклик", Horizon.LATER, time)
        val (selected, other) = data.challenges
        data = data.addAction(selected.id, "Другий захід")
            .addAction(selected.id, "Перший захід")
            .addAction(other.id, "Сторонній захід")
        val first = data.challengeActions(selected.id).first()
        data = data.editAction(first.id) { it.copy(done = true, note = "Примітка до заходу") }
        val draft = selected.copy(
            title = "Оновлений #1", horizon = Horizon.DAY, immediate = true,
            status = Status.NEEDS_PLANNING, reviewAt = time, response = "**Чернетка відповіді**",
        )

        val export = data.exportMarkdown(draft, time)
        assertTrue(export.startsWith("# Оновлений \\#1\n"))
        assertTrue(export.contains("- Горизонт реагування: 10 годин"))
        assertTrue(export.contains("- Статус: Потребує планування"))
        assertTrue(export.contains("- Негайне реагування: так"))
        assertTrue(export.contains("- Наступний перегляд:"))
        assertTrue(export.contains("**Чернетка відповіді**"))
        assertTrue(export.contains("- [x] Перший захід\n  — Примітка до заходу"))
        assertTrue(export.contains("- [ ] Другий захід"))
        assertFalse(export.contains("Інший виклик"))
        assertFalse(export.contains("Сторонній захід"))
        assertFalse(export.contains("Пацієнт A"))
        assertEquals("Обраний", data.challenges.first().title)
    }

    @Test
    fun multilineActionSurvivesPersistenceAndExportsAsOneChecklistItem() {
        var data = singleCase.addChallenge(caseId, "Виклик", Horizon.HOUR, time)
        val challenge = data.challenges.single()
        data = data.addAction(challenge.id, "Захід")
        val text = "Перший рядок\nДругий рядок\n\n# Окремий абзац"
        val notes = "Примітка\nПродовження"
        data = data.editAction(data.actions.single().id) { it.copy(title = text, note = notes) }
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(data))
        assertEquals(text, restored.actions.single().title)
        assertEquals(notes, restored.actions.single().note)

        val expected = "- [ ] Перший рядок  \n  Другий рядок\n\n  \\# Окремий абзац\n  — Примітка  \n  Продовження"
        assertTrue(restored.exportMarkdown(challenge, time).contains(expected))
        assertTrue(restored.exportMarkdown(restored.activeCase!!, time).contains(expected))
    }
}
