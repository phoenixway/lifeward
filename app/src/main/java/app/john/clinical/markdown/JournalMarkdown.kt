package app.john.clinical.markdown

import app.john.clinical.model.*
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

internal fun Workspace.exportWithRelations(entry: JournalEntry): String = buildString {
    append(exportJournalEntry(entry))
    val index = JournalIndex(this@exportWithRelations)
    val zone = ZoneId.systemDefault()
    fun quote(snapshot: BlockSnapshot) {
        val type = Continuations.type(snapshot.type).label
        val time = Instant.ofEpochMilli(snapshot.occurredAt).atZone(zone).format(exportDate)
        val state = index.state(entry.caseId, snapshot).label
        appendLine("> $type · $time $state".trimEnd())
        snapshot.content.lineSequence().forEach { appendLine("> $it") }
        appendLine()
    }
    appendLine("\n## Історичні цитати")
    val seen = mutableSetOf<String>()
    for (ref in index.byEntry[entry.id].orEmpty()) {
        for (connection in index.adjacent[ref].orEmpty()) {
            if (!seen.add(connection.link.id)) continue
            quote(connection.here)
            appendLine("**${connection.label}**")
            quote(connection.other)
        }
    }
}
