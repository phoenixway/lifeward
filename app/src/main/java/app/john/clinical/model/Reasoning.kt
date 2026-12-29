package app.john.clinical.model

import java.util.UUID

internal data class Tension(val first: BlockSnapshot, val second: BlockSnapshot,
    val stale: Boolean, val resolution: BlockSnapshot?)

internal data class DocumentCheck(val subject: Subject, val title: String, val changed: Long?,
    val reviewed: Long?, val changedSources: List<BlockSnapshot>)

// A live projection. A conclusion about one pair must not resolve other contradictions.
internal class Reasoning(val index: JournalIndex, val caseId: String) {
    private val data = index.data
    private val owner = data.cases.single { it.id == caseId }
    private val nodes = data.caseJournal(caseId).flatMap { entry ->
        if (entry.blockIds == null) emptyList() else entry.savedBlocks().mapNotNull { b ->
            if (b.block.fenced || b.block.content.isBlank() ||
                b.block.type.id !in setOf("hypothesis","decision","reminder")) null else entry.snapshot(b)
        }
    }
    val hypotheses = nodes.filter { it.type == "hypothesis" }
    val decisions = nodes.filter { it.type == "decision" }
    val scenarios = nodes.filter { it.type == "reminder" && (it.content.startsWith("Якщо ") ||
        connections(it).any { edge -> edge.outgoing && edge.link.relation == Relation.BASIS.id &&
            edge.other.type == "decision" }) }

    fun connections(q: BlockSnapshot) = index.adjacent[q.ref].orEmpty().filter { it.here == q }
    fun current(q: BlockSnapshot) = index.state(caseId,q) == QuoteState.CURRENT
    fun evidence(q: BlockSnapshot, positive: Boolean) = connections(q).filter {
        if (positive) !it.outgoing && it.link.relation == Relation.SUPPORTS.id
        else it.link.relation == Relation.CONTRADICTS.id
    }.map { it.other }

    private fun conclusions(q: BlockSnapshot) = connections(q).filter {
        !it.outgoing && it.link.relation == Relation.REVISES.id &&
            it.other.type == "conclusion" && current(it.other)
    }.map { it.other }

    fun closedBy(q: BlockSnapshot) = connections(q).lastOrNull {
        !it.outgoing && it.link.relation == Relation.SUPERSEDES.id &&
            it.other.type == "conclusion" && current(it.other)
    }?.other

    val tensions = data.journalNetwork.links.filter {
        it.caseId == caseId && it.relation == Relation.CONTRADICTS.id
    }.map { edge ->
        val a = data.journalNetwork.quotes.getValue(edge.source)
        val b = data.journalNetwork.quotes.getValue(edge.target)
        val stale = !current(a) || !current(b)
        val result = if (stale) null else conclusions(a).lastOrNull { r ->
            r in conclusions(b) && connections(r).count { it.outgoing && it.link.relation == Relation.REVISES.id } == 2
        }
        Tension(a,b,stale,result)
    }

    private fun check(subject: Subject, title: String): DocumentCheck {
        val latest = data.domain.latest(subject)
        val reviews = data.domain.reviews.filter { it.versionId == latest?.id }
        val events = reviews.mapTo(mutableSetOf()) { it.id }
        latest?.let { events.add(it.id) }
        val sources = data.domain.materials.filter { it.subject == subject && it.eventId in events }
            .associate { it.quote.ref to it.quote }.values
        return DocumentCheck(subject,title,latest?.changedAt,reviews.lastOrNull()?.reviewedAt,
            sources.filterNot(::current))
    }
    val documents = buildList {
        add(check(owner.modelSubject(),"Модель кейсу"))
        for (c in data.caseChallenges(caseId).filter { it.status != Status.DONE }) {
            for (kind in listOf(SubjectKind.MODEL,SubjectKind.STRATEGY))
                add(check(c.subject(kind),c.title + " · " + kind.label))
        }
    }
}

internal fun Workspace.reasonNote(caseId: String, text: String, response: String? = null,
    decision: BlockSnapshot? = null, now: Long = System.currentTimeMillis()): Workspace {
    requireSources(caseId,listOfNotNull(decision))
    require(text.isNotBlank() && now >= 0 && (decision == null || decision.type == "decision" && response != null))
    require(response == null || response.isNotBlank())
    val type = if (response == null) "hypothesis" else "reminder"
    val body = if (response == null) text.trim() else "Якщо " + text.trim() + " → " + response.trim()
    require(body.none { it == '\n' || it == '\r' })
    val entry = JournalEntry(UUID.randomUUID().toString(),caseId,now,"",
        Continuations.type(type).marker + " " + body,syntaxVersion = JournalSyntax.CURRENT)
    val next = saveJournalEntry(entry)
    val saved = next.journalEntries.last()
    val quote = saved.snapshot(saved.savedBlocks().single())
    require(quote.type == type && quote.content == body)
    return if (decision == null) next else next.connect(listOf(LinkRequest(quote,decision,Relation.BASIS)))
}

internal fun Workspace.linkEvidence(h: BlockSnapshot, source: BlockSnapshot, positive: Boolean): Workspace {
    requireSources(h.caseId,listOf(h,source))
    require(h.type == "hypothesis" && h.ref != source.ref)
    val relation = if (positive) Relation.SUPPORTS else Relation.CONTRADICTS
    return connect(listOf(LinkRequest(source,h,relation)))
}
