package app.john.clinical.model

import kotlinx.serialization.Serializable

@Serializable
data class CheckpointReview(
    val caseId: String, val challengeId: String?, val due: Long, val reviewed: Long, val next: Long?,
)

internal fun afterMinutes(now: Long, minutes: Int): Long {
    require(now >= 0 && minutes > 0 && now <= Long.MAX_VALUE - minutes * 60000L)
    return now + minutes * 60000L
}

internal fun Workspace.scheduleReview(caseId: String, challengeId: String?, due: Long?, expected: Long?,
    reviewed: Boolean = false, now: Long = System.currentTimeMillis()): Workspace {
    val case = requireNotNull(cases.singleOrNull { it.id == caseId && it.archivedAt == null })
    require(now >= 0 && (due == null || due > now))
    val updated = if (challengeId == null) {
        require(case.reviewAt == expected)
        copy(cases = cases.map { if (it.id == caseId) it.copy(reviewAt = due) else it })
    } else {
        require(challenges.any { it.id == challengeId && it.caseId == caseId && it.status != Status.DONE && it.reviewAt == expected })
        editChallenge(challengeId, now) { it.copy(reviewAt = due) }
    }
    if (!reviewed) return updated
    val record = CheckpointReview(caseId, challengeId, requireNotNull(expected), now, due)
    return updated.copy(checkpointReviews = checkpointReviews + record)
}

internal fun Workspace.validateSchedule() {
    cases.forEach { c ->
        c.pauseNote?.let { require(it.text.isNotBlank() && it.at >= 0) }
        c.contextMark?.let { require(it.at >= 0 && it.caseId == c.id && it.tokens.none(String::isBlank)) }
    }
    val casesById = cases.associateBy { it.id }
    val owners = challenges.associate { it.id to it.caseId }
    require(cases.all { it.reviewAt == null || it.reviewAt >= 0 })
    require(challenges.all { it.returnWhen == null ||
        (it.returnWhen.isNotBlank() && !it.immediate && it.status != Status.DONE) })
    require(checkpointReviews.all {
        it.caseId in casesById && (it.challengeId == null || owners[it.challengeId] == it.caseId) &&
            it.reviewed >= 0 && (it.next == null || it.next > it.reviewed)
    })
}

internal enum class AgendaKind(val label: String) {
    REVIEW("Перегляд"), EFFECT("Оцінка"), RETURN("Повернення"), ACTION("Захід"), PLAN("Виклик")
}

internal data class AgendaItem(
    val caseId: String, val kind: AgendaKind, val title: String, val at: Long? = null,
    val challenge: ClinicalChallenge? = null, val execution: Execution? = null, val action: ClinicalAction? = null,
) {
    fun due(now: Long) = at != null && at <= now
    fun rank(now: Long) = when {
        challenge?.immediate == true && (kind == AgendaKind.ACTION || kind == AgendaKind.PLAN) -> 0
        due(now) -> 1
        at != null && at - now <= 3600000L -> 2
        kind == AgendaKind.EFFECT && at == null -> 3
        kind == AgendaKind.RETURN -> 7
        challenge?.horizon == Horizon.HOUR && at == null -> 4
        at != null -> 5
        else -> 6
    }
}

internal fun Workspace.agenda(now: Long, only: String? = null): List<AgendaItem> {
    val active = cases.filter { it.archivedAt == null && (only == null || it.id == only) }.associateBy { it.id }
    val owners = challenges.filter { it.caseId in active }.associateBy { it.id }
    val work = actions.filter { it.challengeId in owners }.associateBy { it.id }
    val pending = work.values.filter { !it.done && it.cancelledAt == null }.groupBy { it.challengeId }
    val events = domain.executions.associateBy { it.id }
    return buildList {
        for (case in active.values) case.reviewAt?.let {
            add(AgendaItem(case.id, AgendaKind.REVIEW, "Кейс", it))
        }
        for (c in owners.values) {
            if (c.status == Status.DONE) continue
            c.reviewAt?.let { add(AgendaItem(c.caseId, AgendaKind.REVIEW, c.title, it, c)) }
            if (c.deferredUntil != null || c.returnWhen != null)
                add(AgendaItem(c.caseId, AgendaKind.RETURN, c.returnWhen ?: c.title, c.deferredUntil, c))
            if (c.isDeferred(now)) continue
            val tasks = pending[c.id].orEmpty()
            if (tasks.isEmpty() && (c.immediate || c.status == Status.NEEDS_PLANNING))
                add(AgendaItem(c.caseId, AgendaKind.PLAN, c.title, challenge = c))
            for (task in tasks) add(AgendaItem(c.caseId, AgendaKind.ACTION, task.title, challenge = c, action = task))
        }
        for (p in domain.effects) {
            if (p.caseId !in active) continue
            val e = events[p.executionId] ?: continue
            if (p.pending(this@agenda, e)) add(AgendaItem(p.caseId, AgendaKind.EFFECT, p.expectation,
                p.due(e), owners[work[p.actionId]?.challengeId], execution = e))
        }
    }.sortedWith(compareBy<AgendaItem> { it.rank(now) }.thenBy { it.at ?: Long.MAX_VALUE }
        .thenBy { it.challenge?.horizon }.thenBy { it.challenge?.priorityOrder }.thenBy { it.action?.priorityOrder })
}

// Alert once for previously armed instants that are still relevant, including delayed deliveries.
internal data class ReminderBatch(val future: Set<Long>, val notify: Boolean)

internal fun reminderBatch(times: Set<Long>, armed: Set<Long>, now: Long) =
    ReminderBatch(times.filterTo(hashSetOf()) { it > now }, times.any { it <= now && it in armed })
