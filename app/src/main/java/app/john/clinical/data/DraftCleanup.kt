package app.john.clinical.data

import app.john.clinical.model.*
import kotlinx.serialization.json.Json
import com.google.gson.Gson

internal val draftJson = Gson()

internal fun Subject.draftKey() = "document/$caseId/$kind/$id"

internal data class DraftCleanup(
    val removed: Set<String>,
    val retained: String?,
    val clear: Boolean,
    val challenges: Set<String>,
    val actions: Set<String>,
) {
    fun clean(key: String, value: String): String? {
        if (clear) return null
        if (key.startsWith("recognition/")) {
            if (removed.isEmpty()) return value
            val edit = Json.decodeFromString(RecognitionEdit.serializer(), value)
            return if (edit.entryId in removed) null else value
        }
        if (key.startsWith("observations/")) {
            val draft = Json.decodeFromString(ObservationDraft.serializer(), value)
            val sources = draft.sources.mapNotNull {
                when (it.ref.entryId) {
                    retained -> it.copy(lost = LostBlock.ENTRY_DELETED)
                    in removed -> null
                    else -> it
                }
            }
            if (sources == draft.sources) return value
            return Json.encodeToString(ObservationDraft.serializer(), draft.copy(sources = sources, timeConfirmed = false))
        }
        if (key.startsWith("document/")) {
            val draft = draftJson.fromJson(value, DocumentDraft::class.java)
            if (draft.owner?.id in challenges) return null
            val sources = draft.sources.filterNot { it.ref.entryId in removed && it.ref.entryId != retained }
            if (sources == draft.sources) return value
            return draftJson.toJson(draft.copy(sources = sources, invalidated = true))
        }
        if (!key.startsWith("entry/")) return value
        val draft = JournalDraft.decode(value)
        if (draft.entry.id in removed) return null
        val reply = draft.reply
        val sources = reply?.sources?.filterNot {
            it.snapshot.ref.entryId in removed && it.snapshot.ref.entryId != retained
        }
        val cleaned = draft.copy(
            reply = if (reply == null || sources == null) null else reply.copy(sources = sources),
            execution = draft.execution?.takeUnless { it.actionId in actions },
            action = draft.action?.takeUnless { it.id in actions },
            entry = if (draft.entry.challengeId in challenges) draft.entry.copy(challengeId = null) else draft.entry,
        )
        return if (cleaned == draft) value else cleaned.encode()
    }

    companion object {
        fun between(before: Workspace?, after: Workspace): DraftCleanup? {
            if (before == null) return DraftCleanup(emptySet(), null, true, emptySet(), emptySet())
            val entries = before.journalEntries.map { it.id }.toSet() - after.journalEntries.map { it.id }.toSet()
            val owners = before.challenges.map { it.id }.toSet() - after.challenges.map { it.id }.toSet()
            val actions = before.actions.map { it.id }.toSet() - after.actions.map { it.id }.toSet()
            if (entries.isEmpty() && owners.isEmpty() && actions.isEmpty()) return null
            return DraftCleanup(entries, after.keepDeletedQuotes, false, owners, actions)
        }
    }
}
