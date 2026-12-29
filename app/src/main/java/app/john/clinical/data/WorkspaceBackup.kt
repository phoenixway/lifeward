package app.john.clinical.data

import app.john.clinical.model.*
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

@OptIn(ExperimentalSerializationApi::class)
internal object WorkspaceBackup {
    private const val FORMAT = "app.john.clinical"
    private const val VERSION = 11
    private val json = Json { encodeDefaults = true }

    @Serializable
    private data class Backup(val format: String, val version: Int, val workspace: Workspace)

    fun write(workspace: Workspace, output: OutputStream) {
        workspace.validate()
        json.encodeToStream(Backup(FORMAT, VERSION, workspace), output)
    }

    fun read(input: InputStream): Workspace {
        val backup = json.decodeFromStream<Backup>(input)
        require(backup.format == FORMAT && backup.version in 1..VERSION)
        if (backup.version == 1) require(backup.workspace.journalEntries.all { it.syntaxVersion == JournalSyntax.LEGACY })
        if (backup.version < 3) require(backup.workspace.journalEntries.none { it.needsReview })
        if (backup.version < 4) require(backup.workspace.journalNetwork == JournalNetwork())
        if (backup.version < 5) {
            require(backup.workspace.domain == JournalDomain())
            require(backup.workspace.actions.none { it.cancelledAt != null })
        }
        if (backup.version < 6) {
            require(backup.workspace.catalog == ParameterCatalog() && backup.workspace.observations.sessions.isEmpty())
        }
        if (backup.version < 7) {
            require(backup.workspace.recognitionDecisions.isEmpty())
            require(backup.workspace.observations.sessions.none { s -> s.history.any { it.recognition != null } })
        }
        if (backup.version < 8) require(backup.workspace.domain.effects.isEmpty())
        if (backup.version < 9) require(backup.workspace.checkpointReviews.isEmpty() &&
            backup.workspace.cases.none { it.reviewAt != null } && backup.workspace.challenges.none { it.returnWhen != null })
        if (backup.version < 10) require(backup.workspace.cases.none { it.pauseNote != null || it.contextMark != null })
        if (backup.version < 11) require(backup.workspace.journalEntries.all { it.syntaxVersion in 0..1 })
        backup.workspace.validate()
        return backup.workspace
    }

    private fun <T> List<T>.indexById(id: (T) -> String): Map<String, T> {
        val index = associateBy(id)
        require(index.size == size && index.keys.none { it.isBlank() })
        return index
    }

    private fun Workspace.validate() {
        JournalIndex(this).validate()
        validateSchedule()
        validateObservations()
        val casesById = cases.indexById(ClinicalCase::id)
        val challengesById = challenges.indexById(ClinicalChallenge::id)
        val actionsById = actions.indexById(ClinicalAction::id)
        notes.indexById(MarkdownNote::id)
        journalEntries.indexById(JournalEntry::id)

        require(activeCaseId == null || activeCase != null)
        require(challenges.all { it.caseId in casesById })
        require(actions.all { it.challengeId in challengesById })

        fun checkOwner(caseId: String, challengeId: String?) {
            require(caseId in casesById)
            require(challengeId == null || challengesById[challengeId]?.caseId == caseId)
        }
        for (note in notes) {
            val (caseId, challengeId, actionId) = note.owner
            checkOwner(caseId, challengeId)
            if (actionId != null) {
                require(challengeId != null && actionsById[actionId]?.challengeId == challengeId)
            }
        }
        for (entry in journalEntries) {
            checkOwner(entry.caseId, entry.challengeId)
            entry.validateBlocks()
        }
    }
}
