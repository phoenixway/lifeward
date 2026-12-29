package app.john.clinical.model

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PauseNote(val text: String, val at: Long)

// Only the last explicit comparison point. No copied clinical text.
@Serializable
data class ContextMark(val caseId: String, val at: Long, val tokens: Set<String>)

internal data class ContextRow(val at: Long, val label: String, val body: String, val detail: String = "")
internal data class CaseContext(
    val caseId: String, val tokens: Set<String>, val recent: List<ContextRow>, val changes: List<ContextRow>,
    val removed: Int, val decisions: List<ContextRow>, val questions: List<ContextRow>,
    val pending: List<ContextRow>, val readings: List<ContextRow>, val executions: List<ContextRow>,
)

internal fun Workspace.pause(caseId: String, expected: PauseNote?, text: String, at: Long): Workspace {
    val c = requireNotNull(cases.singleOrNull { it.id == caseId && it.archivedAt == null })
    require(c.pauseNote == expected && at >= 0)
    val note = text.trim().takeIf { it.isNotEmpty() }?.let { PauseNote(it, at) }
    return copy(cases = cases.map { if (it.id == caseId) it.copy(pauseNote = note) else it })
}

internal fun Workspace.markContext(source: Workspace, caseId: String, summary: CaseContext, at: Long): Workspace {
    require(this === source && summary.caseId == caseId && at >= 0 && cases.any { it.id == caseId && it.archivedAt == null })
    return copy(cases = cases.map {
        if (it.id == caseId) it.copy(contextMark = ContextMark(caseId, at, summary.tokens)) else it
    })
}

// Compare identities/revisions rather than occurrence time. Late entries and corrections count.
internal fun Workspace.caseContext(caseId: String): CaseContext {
    val c = cases.single { it.id == caseId }
    val old = c.contextMark?.tokens
    val tokens = linkedSetOf<String>()
    val recent = mutableListOf<ContextRow>()
    val changes = mutableListOf<ContextRow>()
    val decisions = mutableListOf<ContextRow>()
    val pending = mutableListOf<ContextRow>()
    val questions = mutableListOf<ContextRow>()
    val readings = mutableListOf<ContextRow>()
    val executions = mutableListOf<ContextRow>()
    val digest = MessageDigest.getInstance("SHA-256")
    fun stamp(s: String) = digest.digest(s.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
    fun add(token: String, row: ContextRow, visible: Boolean = true) {
        tokens.add(token)
        if (visible) recent.add(row)
        if (old != null && token !in old) changes.add(row)
    }
    val index = JournalIndex(this)
    for (e in caseJournal(caseId)) {
        val row = ContextRow(e.occurredAt, e.title.ifBlank { "Журнал" }, e.markdown)
        add("j:" + stamp(Json.encodeToString(e)), row)
        if (e.needsReview) pending.add(row)
        if (e.blockIds == null) continue
        for (b in e.savedBlocks()) {
            val block = b.block
            unstructuredObservation(e,b)?.let { q ->
                readings.add(ContextRow(q.occurredAt,"Текстове спостереження · час запису",q.content))
            }
            if (block.fenced || block.type.id !in listOf("decision", "question")) continue
            val q = e.snapshot(b)
            val links = index.adjacent[q.ref].orEmpty().filter { it.here == q && it.other.caseId == caseId }
            if (q.type == "decision") {
                val reasons = links.filter { it.outgoing && it.link.relation == Relation.BASIS.id }
                    .joinToString("\n") {
                        val label = if (index.state(caseId,it.other) == QuoteState.CURRENT) "Підстава" else "Історична підстава"
                        label + " · " + it.other.content
                    }
                decisions.add(ContextRow(q.occurredAt,"Рішення",q.content,reasons))
            } else if (links.none { !it.outgoing && it.link.relation == Relation.ANSWERS.id &&
                    index.state(caseId,it.other) == QuoteState.CURRENT }) {
                questions.add(ContextRow(q.occurredAt,"Питання без зв’язаної відповіді",q.content))
            }
        }
    }
    val titles = caseChallenges(caseId).associate { it.id to it.title }
    for (v in domain.versions) {
        if (v.subject.caseId != caseId) continue
        val at = v.changedAt ?: continue
        val label = v.subject.kind.label + titles[v.subject.id]?.let { " · " + it }.orEmpty()
        add("v:"+v.id, ContextRow(at,label,v.body.ifBlank { "Текст очищено" }))
    }
    val events = domain.executions.filter { it.caseId == caseId }.associateBy { it.id }
    for (e in events.values) {
        val label = when {
            e.voidedAt != null -> "Виконання скасовано"
            e.occurredAt == null -> "Виконано · час внесення"
            else -> "Виконано"
        }
        val row = ContextRow(e.voidedAt ?: e.timestamp,label,e.title)
        add("e:"+stamp(Json.encodeToString(e)),row,e.voidedAt == null)
        if (e.voidedAt == null) executions.add(row)
    }
    for (p in domain.effects) {
        if (p.caseId != caseId) continue
        val a = p.latest ?: continue
        val changed = p.changed(this,events[p.executionId])
        add("a:"+stamp(Json.encodeToString(p))+changed,ContextRow(a.savedAt,
            if (changed) "Оцінка · джерело змінилося" else "Оцінка · час внесення",
            p.expectation+" · "+a.verdict.label+" "+a.note))
    }
    var shown = 0
    for (s in observations.sessions.filter { it.caseId == caseId }.sortedByDescending { it.timestamp }) {
        val r = s.current
        val key = "o:"+r.operation
        val visible = !r.void && shown++ < 6
        if (!visible && (old == null || key in old)) {
            tokens.add(key)
            continue
        }
        val label = when {
            r.void -> "Реєстрацію скасовано"
            r.context.observedAt == null -> "Час невідомий · внесено"
            r.context.precision == TimePrecision.APPROXIMATE -> "Приблизний час"
            else -> "Спостереження"
        }
        val row = ContextRow(if (r.void) r.savedAt else s.timestamp,label,s.summary(catalog),r.context.comment)
        add(key,row,visible)
        if (visible) readings.add(row)
    }
    fun List<ContextRow>.ordered() = sortedByDescending { it.at }
    return CaseContext(caseId, tokens, recent.ordered().take(6), changes.ordered(),
        old?.count { it !in tokens } ?: 0, decisions, questions, pending, readings.ordered().take(3),
        executions.ordered().take(3))
}
