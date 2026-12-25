package app.john.clinical.model

import kotlinx.serialization.Serializable

@Serializable
data class NoteOwner(val caseId: String, val challengeId: String? = null, val actionId: String? = null)

@Serializable
data class MarkdownNote(
    val id: String,
    val owner: NoteOwner,
    val title: String,
    val markdown: String,
)

fun Workspace.notesFor(owner: NoteOwner): List<MarkdownNote> = notes.filter { it.owner == owner }

fun Workspace.saveNote(note: MarkdownNote): Workspace {
    val (caseId, challengeId, actionId) = note.owner
    if (note.title.isBlank() || cases.none { it.id == caseId }) return this
    if (challengeId != null && challenges.none { it.id == challengeId && it.caseId == caseId }) return this
    if (actionId != null && actions.none { it.id == actionId && it.challengeId == challengeId }) return this

    val index = notes.indexOfFirst { it.id == note.id }
    val saved = note.copy(title = note.title.trim())
    if (index < 0) return copy(notes = notes + saved)
    if (notes[index].owner != note.owner) return this
    return copy(notes = notes.toMutableList().apply { this[index] = saved })
}

fun Workspace.deleteNote(owner: NoteOwner, id: String): Workspace =
    copy(notes = notes.filterNot { it.owner == owner && it.id == id })
