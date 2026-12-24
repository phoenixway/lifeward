package app.john.clinical.markdown

import app.john.clinical.model.JournalEntry
import app.john.clinical.model.Workspace
import app.john.clinical.model.journalChallengeTitle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun Workspace.exportJournal(entries: List<JournalEntry>): String = buildString {
    appendLine("# Журнал")
    appendJournalEntries(this@exportJournal, entries, "##")
}

fun Workspace.exportJournalEntry(entry: JournalEntry): String = buildString {
    appendJournalEntries(this@exportJournalEntry, listOf(entry), "#")
}.trimStart('\n')

internal fun StringBuilder.appendJournalEntries(data: Workspace, entries: List<JournalEntry>, heading: String) {
    val zone = ZoneId.systemDefault()
    entries.forEach { entry ->
        val timestamp = Instant.ofEpochMilli(entry.occurredAt).atZone(zone).format(exportDate)
        val title = entry.title.takeIf(String::isNotBlank)?.let { " · ${it.markdownInline()}" }.orEmpty()
        appendLine()
        appendLine("$heading $timestamp$title")
        data.journalChallengeTitle(entry)?.let { appendLine("Виклик · ${it.markdownInline()}") }
        appendLine()
        appendLine(entry.markdown)
    }
}

private val exportDate = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm XXX", Locale.ROOT)
