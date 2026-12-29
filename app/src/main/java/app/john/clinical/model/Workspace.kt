package app.john.clinical.model

import java.util.UUID
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable

@Serializable
data class Workspace(
    @Required val cases: List<ClinicalCase> = emptyList(),
    @Required val challenges: List<ClinicalChallenge> = emptyList(),
    @Required val actions: List<ClinicalAction> = emptyList(),
    @Required val activeCaseId: String? = null,
    @Required val theme: ThemeMode = ThemeMode.SYSTEM,
    @Required val notes: List<MarkdownNote> = emptyList(),
    @Required val journalTagIcons: Map<String, String> = emptyMap(),
    @Required val journalEntries: List<JournalEntry> = emptyList(),
    val catalog: ParameterCatalog = ParameterCatalog(),
    val observations: ObservationBook = ObservationBook(),
    val domain: JournalDomain = JournalDomain(),
    val journalNetwork: JournalNetwork = JournalNetwork(),
    val checkpointReviews: List<CheckpointReview> = emptyList(),
    val recognitionDecisions: Map<String, RecognitionDecision> = emptyMap(),
) {
    // One-save hint for local draft cleanup, excluded from both snapshot codecs.
    @kotlinx.serialization.Transient
    @kotlin.jvm.Transient
    internal var keepDeletedQuotes: String? = null

    val activeCase get() = cases.find { it.id == activeCaseId && it.archivedAt == null }

    fun caseChallenges(caseId: String) = challenges.filter { it.caseId == caseId }
        .sortedWith(compareBy(ClinicalChallenge::horizon, ClinicalChallenge::priorityOrder))

    fun challengeActions(challengeId: String) = actions.filter { it.challengeId == challengeId }
        .sortedBy(ClinicalAction::priorityOrder)

    fun addCase(patient: String, notes: String): Workspace {
        val case = ClinicalCase(newId(), patient.trim(), notes.trim())
        return copy(cases = cases + case, activeCaseId = case.id)
    }

    fun editCase(id: String, patient: String, notes: String) =
        copy(cases = cases.map { if (it.id == id) it.copy(patient = patient.trim(), notes = notes.trim()) else it })

    fun updateCaseStatus(id: String, status: CaseStatus) =
        copy(cases = cases.map { if (it.id == id) it.copy(status = status) else it })

    fun updateSituation(id: String, body: String, now: Long = System.currentTimeMillis()): Workspace {
        val subject = cases.find { it.id == id }?.modelSubject() ?: return this
        return copy(cases = cases.map { case ->
            if (case.id == id) case.copy(situationModel = body.takeUnless { it.isBlank() }) else case
        }).trackDocument(this, subject, now)
    }

    fun selectCase(id: String) =
        if (cases.any { it.id == id && it.archivedAt == null }) copy(activeCaseId = id) else this

    fun archiveCase(id: String, now: Long = System.currentTimeMillis()): Workspace {
        val updated = copy(cases = cases.map { if (it.id == id) it.copy(archivedAt = now) else it })
        return if (updated.activeCase == null) {
            updated.copy(activeCaseId = updated.cases.lastOrNull { it.archivedAt == null }?.id)
        } else updated
    }

    fun restoreCase(id: String) =
        copy(cases = cases.map { if (it.id == id) it.copy(archivedAt = null) else it }).selectCase(id)

    fun addChallenge(caseId: String, title: String, horizon: Horizon, now: Long = System.currentTimeMillis()): Workspace {
        if (cases.none { it.id == caseId && it.archivedAt == null }) return this
        return copy(challenges = challenges + ClinicalChallenge(
            newId(), caseId, title.trim(), horizon, nextChallengeOrder(caseId, horizon), now, now,
        ))
    }

    private fun nextChallengeOrder(caseId: String, horizon: Horizon) =
        (challenges.filter { it.caseId == caseId && it.horizon == horizon }.maxOfOrNull { it.priorityOrder } ?: -1L) + 1

    fun editChallenge(id: String, now: Long = System.currentTimeMillis(), edit: (ClinicalChallenge) -> ClinicalChallenge): Workspace {
        val old = challenges.find { it.id == id } ?: return this
        return copy(challenges = challenges.map { item ->
            if (item.id != id) item
            else {
                val updated = edit(item)
                updated.copy(
                    title = updated.title.trim(),
                    priorityOrder = if (updated.horizon == item.horizon) item.priorityOrder
                        else nextChallengeOrder(item.caseId, updated.horizon),
                    deferredUntil = if (updated.immediate || updated.status == Status.DONE) null else updated.deferredUntil,
                    returnWhen = if (updated.immediate || updated.status == Status.DONE) null else updated.returnWhen,
                    reviewAt = if (updated.status == Status.DONE) null else updated.reviewAt,
                    updatedAt = now,
                )
            }
        }).trackDocument(this, old.subject(SubjectKind.MODEL), now)
            .trackDocument(this, old.subject(SubjectKind.STRATEGY), now)
    }

    fun deleteChallenge(id: String): Workspace {
        val title = challenges.find { it.id == id }?.title
        return copy(
            checkpointReviews = checkpointReviews.filterNot { it.challengeId == id },
            domain = domain.remove(id, challengeActions(id).mapTo(hashSetOf()) { it.id }),
            challenges = challenges.filterNot { it.id == id },
            actions = actions.filterNot { it.challengeId == id },
            notes = notes.filterNot { it.owner.challengeId == id },
            journalEntries = journalEntries.map { entry ->
                if (entry.challengeId == id) entry.copy(challengeId = null, formerChallengeTitle = title)
                else entry
            },
        )
    }

    fun moveChallenge(id: String, step: Int, now: Long = System.currentTimeMillis()): Workspace {
        val peers = reorderableChallenges(id, now)
        val source = peers.indexOfFirst { it.id == id }
        val destination = peers.getOrNull(source + step) ?: return this
        return moveChallengeTo(id, destination.id, after = step > 0, now = now)
    }

    fun moveChallengeTo(
        id: String,
        targetId: String,
        after: Boolean,
        now: Long = System.currentTimeMillis(),
    ): Workspace {
        if (id == targetId) return this
        val peers = reorderableChallenges(id, now)
        val source = peers.find { it.id == id } ?: return this
        val reordered = peers.filterNot { it.id == id }.toMutableList()
        val target = reordered.indexOfFirst { it.id == targetId }
        if (target < 0) return this
        reordered.add(if (after) target + 1 else target, source)
        val changed = peers.zip(reordered).mapNotNull { (slot, item) ->
            if (slot.id == item.id) null
            else item.id to item.copy(priorityOrder = slot.priorityOrder, updatedAt = now)
        }.toMap()
        return copy(challenges = challenges.map { changed[it.id] ?: it })
    }

    private fun reorderableChallenges(id: String, now: Long): List<ClinicalChallenge> {
        val source = challenges.find { it.id == id } ?: return emptyList()
        if (source.status == Status.DONE || source.isDeferred(now)) return emptyList()
        return caseChallenges(source.caseId).filter {
            it.horizon == source.horizon && it.immediate == source.immediate && it.status != Status.DONE && !it.isDeferred(now)
        }
    }

    fun addAction(challengeId: String, title: String): Workspace {
        if (challenges.none { it.id == challengeId }) return this
        val order = actions.filter { it.challengeId == challengeId }.minOfOrNull(ClinicalAction::priorityOrder)
            ?.minus(1L) ?: 0L
        return copy(actions = actions + ClinicalAction(newId(), challengeId, title.trim(), order))
    }

    fun editAction(id: String, edit: (ClinicalAction) -> ClinicalAction) =
        copy(actions = actions.map { if (it.id == id) edit(it) else it })

    fun deleteAction(id: String) = copy(
        domain = domain.remove(null, setOf(id)),
        actions = actions.filterNot { it.id == id },
        notes = notes.filterNot { it.owner.actionId == id },
    )

    fun moveAction(id: String, step: Int): Workspace {
        val item = actions.find { it.id == id } ?: return this
        val peers = challengeActions(item.challengeId)
        val other = peers.getOrNull(peers.indexOf(item) + step) ?: return this
        return copy(actions = actions.map {
            when (it.id) {
                id -> it.copy(priorityOrder = other.priorityOrder)
                other.id -> it.copy(priorityOrder = item.priorityOrder)
                else -> it
            }
        })
    }

    fun moveActionTo(id: String, targetId: String, after: Boolean): Workspace {
        if (id == targetId) return this
        val source = actions.find { it.id == id } ?: return this
        val peers = challengeActions(source.challengeId)
        val reordered = peers.filterNot { it.id == id }.toMutableList()
        val target = reordered.indexOfFirst { it.id == targetId }
        if (target < 0) return this

        reordered.add(if (after) target + 1 else target, source)
        val orders = reordered.zip(peers) { item, slot -> item.id to slot.priorityOrder }.toMap()
        return copy(actions = actions.map { action ->
            val order = orders[action.id]
            if (order == null || order == action.priorityOrder) action else action.copy(priorityOrder = order)
        })
    }
}

private fun newId() = UUID.randomUUID().toString()
