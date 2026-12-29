package app.john.clinical.model

import kotlinx.serialization.Serializable

enum class EffectVerdict(val label: String) {
    MET("Справдилось"), PARTIAL("Частково"), MISSED("Не справдилось"),
    UNCERTAIN("Недостатньо даних"), CANCELLED("Знято з контролю")
}

// References point to immutable observation revisions, including the complete measurement group.
@Serializable
data class EffectAssessment(
    val savedAt: Long, val executionTime: Long?, val verdict: EffectVerdict,
    val note: String, val revisions: List<String>,
)

@Serializable
data class EffectPlan(
    val id: String, val caseId: String, val actionId: String, val executionId: String?,
    val createdAt: Long, val expectation: String, val delayMinutes: Int?,
    val history: List<EffectAssessment> = emptyList(),
) {
    val latest get() = history.lastOrNull()

    fun due(event: Execution?): Long? {
        val at = event?.occurredAt ?: return null
        if (event.id != executionId || event.voidedAt != null || delayMinutes == null) return null
        val offset = delayMinutes * 60_000L
        return if (at <= Long.MAX_VALUE - offset) at + offset else null
    }

    fun changed(data: Workspace, event: Execution?): Boolean {
        val assessment = latest ?: return false
        return event?.voidedAt != null || assessment.executionTime != event?.occurredAt ||
            assessment.revisions.any { data.observations.index.revisions[it]?.current?.operation != it }
    }

    fun pending(data: Workspace, event: Execution?): Boolean =
        event?.voidedAt == null && latest?.verdict != EffectVerdict.CANCELLED &&
            (latest == null || latest?.verdict == EffectVerdict.UNCERTAIN || changed(data, event))
}

internal fun Workspace.expectEffect(
    caseId: String, actionId: String, executionId: String?, text: String, minutes: Int?,
    now: Long = System.currentTimeMillis(),
): Workspace {
    val index = DomainIndex(this)
    val action = requireNotNull(index.actions[actionId])
    require(index.challenges[action.challengeId]?.caseId == caseId && index.cases[caseId]?.archivedAt == null)
    if (executionId == null) require(!action.done && action.cancelledAt == null)
    else {
        val event = requireNotNull(index.events[executionId])
        require(event.caseId == caseId && event.actionId == actionId && event.voidedAt == null)
    }
    require(text.isNotBlank() && (minutes == null || minutes > 0) && now >= 0)
    val plan = EffectPlan(observationId(), caseId, actionId, executionId, now, text.trim(), minutes)
    return copy(domain = domain.copy(effects = domain.effects + plan))
}

internal fun Workspace.assessEffect(
    plan: EffectPlan, verdict: EffectVerdict, note: String, revisions: List<String>,
    now: Long = System.currentTimeMillis(),
): Workspace {
    require(plan in domain.effects && cases.any { it.id == plan.caseId && it.archivedAt == null } && now >= 0)
    val event = plan.executionId?.let { id -> domain.executions.singleOrNull { it.id == id } }
    require(event == null && plan.executionId == null && verdict == EffectVerdict.CANCELLED ||
        event != null && event.voidedAt == null && event.caseId == plan.caseId && event.actionId == plan.actionId)
    require(revisions.distinct().size == revisions.size)
    require(revisions.isNotEmpty() || note.isNotBlank() || verdict == EffectVerdict.CANCELLED)
    if (verdict == EffectVerdict.CANCELLED) require(revisions.isEmpty())
    for (revision in revisions) {
        val session = requireNotNull(observations.index.revisions[revision])
        require(session.caseId == plan.caseId && session.current.operation == revision && !session.current.void)
    }
    val result = EffectAssessment(now, event?.occurredAt, verdict, note.trim(), revisions)
    val next = plan.copy(history = plan.history + result)
    return copy(domain = domain.copy(effects = domain.effects.map { if (it.id == plan.id) next else it }))
}

// ClinicalStore loads observation_parts after decoding the core snapshot.
internal fun Workspace.validateEffects() {
    if (domain.effects.isEmpty()) return
    val index = DomainIndex(this)
    val ids = hashSetOf<String>()
    for (plan in domain.effects) {
        require(plan.id.isNotBlank() && ids.add(plan.id) && plan.createdAt >= 0 && plan.expectation.isNotBlank())
        require(plan.delayMinutes == null || plan.delayMinutes > 0)
        val action = requireNotNull(index.actions[plan.actionId])
        require(index.challenges[action.challengeId]?.caseId == plan.caseId)
        plan.executionId?.let {
            val event = requireNotNull(index.events[it])
            require(event.caseId == plan.caseId && event.actionId == plan.actionId)
        }
        for (result in plan.history) {
            require(result.savedAt >= 0 && (result.executionTime == null || result.executionTime >= 0))
            require(result.revisions.distinct().size == result.revisions.size)
            if (result.verdict == EffectVerdict.CANCELLED) require(result.revisions.isEmpty())
            else require(plan.executionId != null && (result.note.isNotBlank() || result.revisions.isNotEmpty()))
            for (id in result.revisions) {
                val session = requireNotNull(observations.index.revisions[id])
                require(session.caseId == plan.caseId && session.history.any { it.operation == id && !it.void })
            }
        }
    }
}
