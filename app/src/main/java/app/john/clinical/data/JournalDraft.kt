package app.john.clinical.data

import app.john.clinical.model.*
import com.google.gson.Gson

internal data class JournalDraft(
    val entry: JournalEntry,
    val iconChanges: Map<String, String?>,
    // Populated only after an explicit transformation on an addressable document.
    val explicitIds: List<String>? = null,
) {
    fun encode(): String = gson.toJson(copy(entry = entry.forEditing()))

    fun idsFor(saved: JournalEntry?): List<String>? {
        if (saved?.blockIds == null || saved.syntaxVersion != entry.syntaxVersion) return null
        return explicitIds ?: entry.withBlockIds(saved).blockIds
    }

    fun apply(edit: JournalEdit, saved: JournalEntry?) =
        copy(entry = entry.copy(markdown = edit.text), explicitIds = edit.ids(idsFor(saved)))

    fun type(text: String): JournalDraft {
        val next = entry.copy(markdown = text)
        val ids = explicitIds?.let { next.withBlockIds(entry.copy(blockIds = it)).blockIds }
        return copy(entry = next, explicitIds = ids)
    }

    // A stale target is never resolved by its old line number in a changed draft.
    fun locate(saved: JournalEntry, orders: Set<Int>): Set<Int>? {
        if (entry.id != saved.id || entry.caseId != saved.caseId || entry.syntaxVersion != saved.syntaxVersion) return null
        if (entry.markdown == saved.markdown && explicitIds == null) {
            val blocks = parseJournal(entry.markdown, entry.syntaxVersion)
            return orders.takeIf { it.all { order -> order in blocks.indices } }
        }
        val index = idsFor(saved)?.withIndex()?.associate { it.value to it.index } ?: return null
        return orders.mapTo(mutableSetOf()) { order ->
            val id = saved.blockIds?.getOrNull(order) ?: return null
            index[id] ?: return null
        }
    }

    companion object {
        private val gson = Gson()
        fun decode(json: String): JournalDraft = gson.fromJson(json, JournalDraft::class.java)
    }
}

internal fun JournalEntry.forEditing() =
    copy(blockIds = null, reviewEntry = false, reviewBlocks = null, reviewMoved = false)
