package app.john.clinical

import app.john.clinical.data.WorkspaceBackup
import app.john.clinical.data.WorkspaceCodec
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class WorkspaceBackupTest {
    private val data = Workspace(
        cases = listOf(
            ClinicalCase("current", "Кейс А", "Текст", situationModel = "# Стан", status = CaseStatus.PLAN),
            ClinicalCase("archived", "Кейс Б", "", archivedAt = 50L),
        ),
        challenges = listOf(
            ClinicalChallenge("first", "current", "Огляд", Horizon.DAY, 1, 10, 20,
                response = "Відповідь", deferredUntil = 40, reviewAt = 50),
            ClinicalChallenge("second", "archived", "Контроль", Horizon.HOUR, 0, 5, 10, Status.DONE),
        ),
        actions = listOf(
            ClinicalAction("step", "first", "Захід", -1, true, "Опис"),
            ClinicalAction("another", "second", "Вимірювання", 0),
        ),
        activeCaseId = "current",
        theme = ThemeMode.DARK,
        notes = listOf(
            MarkdownNote("a", NoteOwner("current"), "Кейс", "🔬".repeat(40000)),
            MarkdownNote("b", NoteOwner("archived", "second"), "Виклик", "**Текст**"),
            MarkdownNote("c", NoteOwner("current", "first", "step"), "Захід", "Рядок\n2"),
        ),
        journalTagIcons = mapOf("стан" to "⭐"),
        journalEntries = listOf(
            JournalEntry("event", "current", 5, "", "#стан", "first", tags = listOf("стан")),
            JournalEntry("old", "archived", 7, "", "Запис", formerChallengeTitle = "Минулий"),
        ),
    )

    private fun export(workspace: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(workspace, it)
        it.toString("UTF-8")
    }

    private fun read(file: String) = WorkspaceBackup.read(file.byteInputStream())

    @Test
    fun roundTripIncludesArchiveAndSurvivesStorageReload() {
        val restored = read(export(data))
        assertEquals(data, restored)
        assertEquals(data, WorkspaceCodec.decode(WorkspaceCodec.encode(restored)))
        assertEquals(Workspace(), read(export(Workspace())))
        val legacy = WorkspaceCodec.decode("""{"theme":"LIGHT"}""")
        assertEquals(legacy, read(export(legacy)))
    }

    @Test
    fun rejectsIncompleteForeignOrIncompatibleFiles() {
        val file = export(Workspace())
        for (invalid in listOf(
            "{}", file.dropLast(1), file + "{}", file.replace("app.john.clinical", "other"),
            file.replace("\"version\":10", "\"version\":11"), file.replace("\"cases\":[],", ""),
            file.replace("SYSTEM", "UNKNOWN"), file.replace("\"cases\":[]", "\"cases\":[null]"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { read(invalid) }
        }
    }

    @Test
    fun rejectsDuplicateIdsAndBrokenLinksBeforeReplacement() {
        val file = export(data.copy(notes = data.notes.takeLast(1)))
        for (invalid in listOf(
            file.replace("\"id\":\"archived\"", "\"id\":\"current\""),
            file.replace("\"activeCaseId\":\"current\"", "\"activeCaseId\":\"archived\""),
            file.replace("\"caseId\":\"current\"", "\"caseId\":\"missing\""),
            file.replace("\"actionId\":\"step\"", "\"actionId\":\"another\""),
            file.replace("\"challengeId\":\"first\"", "\"challengeId\":\"missing\""),
            file.replace("\"id\":\"event\",\"caseId\":\"current\"", "\"id\":\"event\",\"caseId\":\"archived\""),
        )) {
            assertNotEquals(file, invalid)
            assertThrows(IllegalArgumentException::class.java) { read(invalid) }
        }
    }
}
