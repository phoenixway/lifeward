package app.john.clinical.model

import java.util.UUID

internal fun Workspace.body(subject: Subject): String {
    if (subject.kind == SubjectKind.CASE_MODEL)
        return cases.single { it.id == subject.id && it.id == subject.caseId }.situationModel.orEmpty()
    val owner = challenges.single { it.id == subject.id && it.caseId == subject.caseId }
    return when (subject.kind) {
        SubjectKind.STRATEGY -> owner.response
        SubjectKind.MODEL -> owner.situationModel.orEmpty()
        else -> error("Невідомий документ")
    }
}

internal fun Workspace.trackDocument(previous: Workspace, subject: Subject, now: Long): Workspace {
    val before = previous.body(subject)
    val after = body(subject)
    if (before == after) return this
    val base = withBaseline(subject, before)
    val version = TextVersion(UUID.randomUUID().toString(), subject, after, now)
    return base.copy(domain = base.domain.copy(versions = base.domain.versions + version))
}

private fun Workspace.withBaseline(subject: Subject, text: String): Workspace {
    if (domain.latest(subject) != null) return this
    val baseline = TextVersion(UUID.randomUUID().toString(), subject, text, null)
    return copy(domain = domain.copy(versions = domain.versions + baseline))
}

internal data class DocumentDraft(
    val subject: Subject,
    val original: String,
    val versionId: String?,
    val owner: ClinicalChallenge?,
    val sources: List<BlockSnapshot>,
    val text: String = original,
    val id: String = UUID.randomUUID().toString(),
    val invalidated: Boolean = false,
) {
    fun current(data: Workspace): Boolean {
        if (invalidated || data.domain.latest(subject)?.id != versionId ||
            data.cases.none { it.id == subject.caseId && it.archivedAt == null }) return false
        if (owner != null && owner !in data.challenges) return false
        return data.body(subject) == original && runCatching { data.requireSources(subject.caseId, sources) }.isSuccess
    }

    fun commit(data: Workspace, review: Boolean, now: Long = System.currentTimeMillis()): Workspace {
        require(current(data))
        val next: Workspace
        val eventId: String
        if (review) {
            require(text == original && data.domain.reviews.none { it.id == id })
            val base = data.withBaseline(subject, original)
            val event = TextReview(id, requireNotNull(base.domain.latest(subject)).id, now)
            next = base.copy(domain = base.domain.copy(reviews = base.domain.reviews + event))
            eventId = id
        } else {
            next = when (subject.kind) {
                SubjectKind.CASE_MODEL -> data.updateSituation(subject.id, text, now)
                SubjectKind.MODEL -> data.editChallenge(subject.id, now) { it.copy(situationModel = text.takeUnless(String::isBlank)) }
                SubjectKind.STRATEGY -> data.editChallenge(subject.id, now) { it.copy(response = text) }
                else -> error("Невідомий документ")
            }
            require(next.body(subject) != original)
            eventId = requireNotNull(next.domain.latest(subject)).id
        }
        return next.attach(subject, sources, Relation.BASIS, eventId)
    }
}

internal fun Workspace.document(subject: Subject, sources: List<BlockSnapshot>) =
    DocumentDraft(subject, body(subject), domain.latest(subject)?.id, DomainIndex(this).challenge(subject), sources)
