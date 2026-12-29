package app.john.clinical.model

import java.util.UUID
import kotlinx.serialization.Serializable

enum class SubjectKind(val label: String) {
    CHALLENGE("Виклик"), ACTION("Захід"), EXECUTION("Виконання"),
    CASE_MODEL("Модель кейсу"), MODEL("Модель виклику"), STRATEGY("Стратегія")
}

@Serializable
data class Subject(val caseId: String, val kind: SubjectKind, val id: String)

fun ClinicalAction.subject(caseId: String) = Subject(caseId, SubjectKind.ACTION, id)
fun ClinicalChallenge.subject(kind: SubjectKind = SubjectKind.CHALLENGE) = Subject(caseId, kind, id)
fun ClinicalCase.modelSubject() = Subject(id, SubjectKind.CASE_MODEL, id)

@Serializable
data class Execution(
    val id: String,
    val caseId: String,
    val actionId: String,
    val title: String,
    val occurredAt: Long?,
    val recordedAt: Long,
    val voidedAt: Long? = null,
    val corrections: List<TimeCorrection> = emptyList(),
) {
    val subject get() = Subject(caseId, SubjectKind.EXECUTION, id)
    val timestamp get() = occurredAt ?: recordedAt
}

@Serializable
data class TimeCorrection(val previous: Long?, val correctedAt: Long)

// Null timestamp is the known baseline. A review references a version without copying its text.
@Serializable
data class TextVersion(val id: String, val subject: Subject, val body: String, val changedAt: Long?)

@Serializable
data class TextReview(val id: String, val versionId: String, val reviewedAt: Long)

@Serializable
data class Material(
    val subject: Subject,
    val quote: BlockSnapshot,
    val relation: String,
    val eventId: String? = null,
)

@Serializable
data class JournalDomain(
    val materials: List<Material> = emptyList(),
    val executions: List<Execution> = emptyList(),
    val versions: List<TextVersion> = emptyList(),
    val reviews: List<TextReview> = emptyList(),
    val effects: List<EffectPlan> = emptyList(),
) {
    fun latest(subject: Subject) = versions.lastOrNull { it.subject == subject }

    fun remove(challengeId: String?, actions: Set<String>): JournalDomain {
        val removed = executions.filter { it.actionId in actions }.mapTo(hashSetOf()) { it.id }
        fun belongs(s: Subject) = when (s.kind) {
            SubjectKind.EXECUTION -> s.id in removed
            SubjectKind.ACTION -> s.id in actions
            SubjectKind.CASE_MODEL -> false
            else -> s.id == challengeId
        }
        val old = versions.filter { belongs(it.subject) }.mapTo(hashSetOf()) { it.id }
        return copy(materials = materials.filterNot { belongs(it.subject) },
            executions = executions.filterNot { it.id in removed }, versions = versions.filterNot { it.id in old },
            reviews = reviews.filterNot { it.versionId in old }, effects = effects.filterNot { it.actionId in actions })
    }

    fun removeEntry(id: String, keep: Boolean) = copy(materials = materials.mapNotNull {
        when {
            it.quote.ref.entryId != id -> it
            keep -> it.copy(quote = it.quote.copy(lost = LostBlock.ENTRY_DELETED))
            else -> null
        }
    })

    fun edited(old: JournalEntry, next: JournalEntry): JournalDomain {
        if (old.blockIds == next.blockIds) return this
        val ids = next.blockIds.orEmpty().toSet()
        val lost = if ((ids - old.blockIds.orEmpty().toSet()).isEmpty()) LostBlock.DELETED else LostBlock.AMBIGUOUS
        return copy(materials = materials.map {
            val q = it.quote
            if (q.ref.entryId == next.id && q.lost == null && q.ref.blockId !in ids)
                it.copy(quote = q.copy(lost = lost)) else it
        })
    }
}

internal class DomainIndex(val data: Workspace) {
    private val domain = data.domain
    val byBlock = domain.materials.groupBy { it.quote.ref }
    val byEntry = domain.materials.groupBy { it.quote.ref.entryId }
    val bySubject = domain.materials.groupBy { it.subject }
    val events = domain.executions.associateBy { it.id }
    val byAction = domain.executions.groupBy { it.actionId }
    val challenges = data.challenges.associateBy { it.id }
    val actions = data.actions.associateBy { it.id }
    val cases = data.cases.associateBy { it.id }

    fun challenge(s: Subject): ClinicalChallenge? {
        val challengeId = when (s.kind) {
            SubjectKind.CASE_MODEL -> return null
            SubjectKind.EXECUTION -> actions[events[s.id]?.actionId]?.challengeId
            SubjectKind.ACTION -> actions[s.id]?.challengeId
            else -> s.id
        }
        return challenges[challengeId]?.takeIf { it.caseId == s.caseId }
    }

    fun label(s: Subject): String? {
        if (s.kind == SubjectKind.CASE_MODEL) return cases[s.id]?.takeIf { it.id == s.caseId }?.patient
        val owner = challenge(s) ?: return null
        return when (s.kind) {
            SubjectKind.ACTION -> actions[s.id]?.title
            SubjectKind.EXECUTION -> events[s.id]?.takeIf { it.caseId == s.caseId }?.title
            else -> owner.title
        }
    }

    fun projected(caseId: String) = domain.executions.filter { event ->
        event.caseId == caseId && event.voidedAt == null &&
            bySubject[event.subject].orEmpty().none { it.relation == Relation.EXECUTION.id && it.quote.lost == null }
    }

    fun validate(journal: JournalIndex) {
        require(actions.values.none { it.cancelledAt != null && (it.done || it.cancelledAt < 0) })
        val versions = domain.versions.associateBy { it.id }
        val reviews = domain.reviews.associateBy { it.id }
        require(events.size == domain.executions.size && versions.size == domain.versions.size &&
            reviews.size == domain.reviews.size && versions.keys.intersect(reviews.keys).isEmpty())
        for (event in domain.executions) {
            require(event.id.isNotBlank() && label(event.subject) != null && event.recordedAt >= 0)
            require(event.voidedAt == null || event.voidedAt >= 0)
            require(event.occurredAt == null || event.occurredAt >= 0)
            require(event.corrections.all { it.correctedAt >= 0 && (it.previous == null || it.previous >= 0) })
        }
        for ((subject, history) in domain.versions.groupBy { it.subject }) {
            require(label(subject) != null && history.first().changedAt == null)
            require(history.all { it.id.isNotBlank() } && history.drop(1).all { it.changedAt != null })
            require(data.body(subject) == history.last().body)
        }
        for (review in domain.reviews) require(review.id.isNotBlank() && review.versionId in versions && review.reviewedAt >= 0)
        val keys = hashSetOf<List<Any?>>()
        for ((s, q, relation, eventId) in domain.materials) {
            require(label(s) != null && s.caseId == q.caseId && q.content.isNotBlank())
            require(keys.add(listOf(s, q.ref, relation, eventId)))
            require(q.type in JournalSyntax.typesV2.map { it.id })
            require(when (journal.state(s.caseId, q)) {
                QuoteState.INVALID -> false
                QuoteState.DELETED -> q.lost == LostBlock.ENTRY_DELETED
                QuoteState.MISSING -> q.lost == LostBlock.DELETED
                else -> true
            })
            if (eventId != null) {
                val version = versions[reviews[eventId]?.versionId ?: eventId]
                require(version?.subject == s && relation == Relation.BASIS.id)
            } else require(when (s.kind) {
                SubjectKind.EXECUTION -> relation == Relation.EXECUTION.id || relation == Relation.OUTCOME.id
                SubjectKind.ACTION, SubjectKind.CHALLENGE -> relation == Relation.RELATED.id || relation == Relation.BASIS.id
                else -> false
            })
        }
    }
}

internal fun Workspace.requireSources(caseId: String, sources: List<BlockSnapshot>, journal: JournalIndex? = null) {
    require(cases.any { it.id == caseId && it.archivedAt == null })
    if (sources.isEmpty()) return
    val index = journal ?: JournalIndex(this)
    require(sources.all { it.content.isNotBlank() && index.state(caseId, it) == QuoteState.CURRENT })
}

internal fun Workspace.attach(subject: Subject, sources: List<BlockSnapshot>,
    relation: Relation = Relation.RELATED, eventId: String? = null): Workspace {
    requireSources(subject.caseId, sources)
    val index = DomainIndex(this)
    require(index.label(subject) != null)
    if (subject.kind == SubjectKind.EXECUTION) require(index.events.getValue(subject.id).voidedAt == null)
    val existing = index.bySubject[subject].orEmpty().filter { it.relation == relation.id && it.eventId == eventId }
        .mapTo(hashSetOf()) { it.quote.ref }
    val additions = sources.filter { existing.add(it.ref) }.map { Material(subject, it, relation.id, eventId) }
    val result = copy(domain = domain.copy(materials = domain.materials + additions))
    JournalIndex(result).validate()
    return result
}

internal fun Workspace.createChallenge(caseId: String, title: String, horizon: Horizon,
    sources: List<BlockSnapshot>): Workspace {
    require(title.isNotBlank() && sources.isNotEmpty())
    requireSources(caseId, sources)
    val next = addChallenge(caseId, title, horizon)
    return next.attach(next.challenges.last().subject(), sources, Relation.BASIS)
}

internal fun Workspace.createAction(owner: ClinicalChallenge, title: String, sources: List<BlockSnapshot>,
    allowAnother: Boolean = false): Workspace {
    require(owner in challenges && sources.isNotEmpty() && title.isNotBlank())
    val refs = sources.mapTo(hashSetOf()) { it.ref }
    require(allowAnother || domain.materials.none {
        it.subject.kind == SubjectKind.ACTION && it.relation == Relation.BASIS.id && it.quote.ref in refs
    })
    val next = addAction(owner.id, title)
    return next.attach(next.actions.last().subject(owner.caseId), sources, Relation.BASIS)
}

internal fun Workspace.register(action: ClinicalAction, sources: List<BlockSnapshot> = emptyList(),
    now: Long = System.currentTimeMillis(), occurredAt: Long? = now): Workspace {
    require(action in actions && !action.done && action.cancelledAt == null && (occurredAt == null || occurredAt in 0..now))
    val caseId = challenges.single { it.id == action.challengeId }.caseId
    requireSources(caseId, sources)
    val index = DomainIndex(this)
    require(sources.none { source -> index.byBlock[source.ref].orEmpty().any {
        it.relation == Relation.EXECUTION.id && index.events[it.subject.id]?.let { e ->
            e.actionId == action.id && e.voidedAt == null
        } == true
    } })
    val event = Execution(UUID.randomUUID().toString(), caseId, action.id, action.title, occurredAt, now)
    val next = editAction(action.id) { it.copy(done = true) }
    val bound = domain.effects.map {
        if (it.actionId == action.id && it.executionId == null && it.history.isEmpty())
            it.copy(executionId = event.id) else it
    }
    return next.copy(domain = domain.copy(executions = domain.executions + event, effects = bound))
        .attach(event.subject, sources, Relation.EXECUTION)
}

internal fun Workspace.cancelPlan(action: ClinicalAction, now: Long = System.currentTimeMillis()): Workspace {
    require(action in actions && !action.done && action.cancelledAt == null)
    val effects = domain.effects.map {
        if (it.actionId == action.id && it.executionId == null && it.history.isEmpty())
            it.copy(history = listOf(EffectAssessment(now, null, EffectVerdict.CANCELLED, "Захід скасовано", emptyList())))
        else it
    }
    return editAction(action.id) { it.copy(cancelledAt = now) }.copy(domain = domain.copy(effects = effects))
}

internal fun Workspace.reopen(action: ClinicalAction): Workspace {
    require(action in actions && (action.done || action.cancelledAt != null))
    return editAction(action.id) { it.copy(done = false, cancelledAt = null) }
}

internal fun Workspace.correct(event: Execution, time: Long? = event.occurredAt, void: Boolean = false,
    now: Long = System.currentTimeMillis()): Workspace {
    require(event in domain.executions && event.voidedAt == null && (time == null || time in 0..now))
    if (!void && time == event.occurredAt) return this
    val updated = if (void) event.copy(voidedAt = now)
        else event.copy(occurredAt = time, corrections = event.corrections + TimeCorrection(event.occurredAt, now))
    val next = copy(domain = domain.copy(executions = domain.executions.map { if (it == event) updated else it }))
    return if (void && domain.executions.last { it.actionId == event.actionId } == event)
        next.editAction(event.actionId) { it.copy(done = false) } else next
}
