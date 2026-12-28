package app.john.clinical.markdown

import app.john.clinical.model.*
import java.time.Instant

private val markdownSpecial = setOf('\\', '`', '*', '_', '{', '}', '[', ']', '(', ')', '#', '+', '.', '!', '|', '~', '<', '>', '-')
internal fun String.markdownInline() = replace(Regex("\\s+"), " ").map {
    if (it in markdownSpecial) "\\$it" else it.toString()
}.joinToString("")

fun Workspace.exportMarkdown(case: ClinicalCase, now: Long = System.currentTimeMillis()) = buildString {
    appendLine("# ${case.patient.markdownInline()}")
    appendLine()
    case.statusLabel?.let { appendLine("- Статус кейсу: $it") }
    appendLine("- Стан кейсу: ${if (case.archivedAt == null) "Активний" else "В архіві"}")
    if (case.notes.isNotBlank()) {
        appendLine()
        appendLine("## Базові відомості")
        appendLine()
        appendLine(case.notes)
    }
    case.situationModel?.takeIf { it.isNotBlank() }?.let { model ->
        appendLine()
        appendLine("## Модель ситуації")
        appendLine()
        appendLine(model)
    }
    appendNotes(notesFor(NoteOwner(case.id)), "##")
    val items = caseChallenges(case.id)
    Horizon.entries.forEach { horizon ->
        appendLine()
        appendLine("## ${horizon.label}")
        items.filter { it.horizon == horizon }.sortedByDescending { it.immediate && it.status != Status.DONE }.forEach { item ->
            appendLine()
            appendLine("### ${item.title.markdownInline()}")
            appendLine()
            appendChallengeContent(this@exportMarkdown, item, challengeActions(item.id), "####", now)
        }
    }
    appendJournalSection(this@exportMarkdown, caseJournal(case.id))
}

fun Workspace.exportMarkdown(challenge: ClinicalChallenge, now: Long = System.currentTimeMillis()) = buildString {
    appendLine("# ${challenge.title.markdownInline()}")
    appendLine()
    appendLine("- Горизонт реагування: ${challenge.horizon.label}")
    appendLine("- Створено: ${Instant.ofEpochMilli(challenge.createdAt)}")
    appendLine("- Оновлено: ${Instant.ofEpochMilli(challenge.updatedAt)}")
    appendChallengeContent(this@exportMarkdown, challenge, challengeActions(challenge.id), "##", now)
    appendJournalSection(this@exportMarkdown, challengeJournal(challenge))
}

private fun StringBuilder.appendJournalSection(data: Workspace, entries: List<JournalEntry>) {
    if (entries.isEmpty()) return
    appendLine()
    appendLine("## Журнал")
    appendJournalEntries(data, entries, "###")
}

private fun StringBuilder.appendChallengeContent(
    workspace: Workspace,
    item: ClinicalChallenge,
    actions: List<ClinicalAction>,
    heading: String,
    now: Long,
) {
    appendLine("- Статус: ${item.status.label}")
    appendLine("- Негайне реагування: ${if (item.immediate) "так" else "ні"}")
    item.reviewAt?.let { appendLine("- Наступний перегляд: ${Instant.ofEpochMilli(it)}") }
    item.deferredUntil?.takeIf { item.status != Status.DONE && item.isDeferred(now) }?.let {
        appendLine("- Відкладено до: ${Instant.ofEpochMilli(it)}")
    }
    item.situationModel?.takeIf { it.isNotBlank() }?.let { model ->
        appendLine()
        appendLine("$heading Модель ситуації")
        appendLine()
        appendLine(model)
    }
    if (item.response.isNotBlank()) {
        appendLine()
        appendLine("$heading Стратегія")
        appendLine()
        appendLine(item.response)
    }
    appendNotes(workspace.notesFor(NoteOwner(item.caseId, item.id)), heading)
    if (actions.isNotEmpty()) {
        appendLine()
        appendLine("$heading Заходи")
        appendLine()
    }
    actions.forEach { action ->
        if (action.cancelledAt != null) appendActionText("- Скасовано · ", action.title)
        else appendActionText("- [${if (action.done) "x" else " "}] ", action.title)
        if (action.note.isNotBlank()) appendActionText("  — ", action.note)
        val notes = workspace.notesFor(NoteOwner(item.caseId, item.id, action.id))
        notes.forEach { note ->
            appendLine()
            appendLine("  **${note.title.markdownInline()}**")
            appendLine()
            note.markdown.lineSequence().forEach { line ->
                appendLine(if (line.isEmpty()) "" else "  $line")
            }
        }
        if (notes.isNotEmpty()) appendLine()
    }
}

private fun StringBuilder.appendNotes(notes: List<MarkdownNote>, heading: String) {
    if (notes.isEmpty()) return
    appendLine()
    appendLine("$heading Нотатки")
    notes.forEach { note ->
        appendLine()
        appendLine("$heading# ${note.title.markdownInline()}")
        appendLine()
        appendLine(note.markdown)
    }
}

private fun StringBuilder.appendActionText(prefix: String, text: String) {
    val lines = text.lines()
    lines.forEachIndexed { index, line ->
        if (line.isNotBlank()) {
            append(if (index == 0) prefix else "  ")
            append(line.markdownInline().trim())
            if (lines.getOrNull(index + 1)?.isNotBlank() == true) append("  ")
        }
        appendLine()
    }
}
