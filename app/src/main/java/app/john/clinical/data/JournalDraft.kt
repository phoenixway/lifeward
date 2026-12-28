package app.john.clinical.data

import app.john.clinical.model.JournalEntry
import com.google.gson.Gson

internal data class JournalDraft(
    val entry: JournalEntry,
    val iconChanges: Map<String, String?>,
) {
    // The committed IDs still belong to the previous text. Reconcile only when saving.
    fun encode(): String = gson.toJson(copy(entry = entry.copy(blockIds = null)))

    companion object {
        private val gson = Gson()
        fun decode(json: String): JournalDraft = gson.fromJson(json, JournalDraft::class.java)
    }
}
