package app.john.clinical.ui.challenge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.markdown.exportMarkdown
import app.john.clinical.model.*
import app.john.clinical.ui.Mint
import app.john.clinical.ui.actions.ActionScreen
import app.john.clinical.ui.actions.ActionsTab
import app.john.clinical.ui.components.Confirm
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.ui.journal.JournalEditorHost
import app.john.clinical.ui.notes.NoteEditorHost
import app.john.clinical.ui.notes.noteRows

private enum class ChallengeTab(val label: String) {
    ACTIONS("Заходи"), RESPONSE("Відповідь"), MODEL("Модель ситуації"), NOTES("Нотатки"), DETAILS("Деталі"),
}

@Composable
internal fun ChallengeScreen(
    data: Workspace,
    item: ClinicalChallenge,
    change: ChangeWorkspace,
    back: () -> Unit,
    copyMarkdown: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    JournalEditorHost(data, item.caseId, change, modifier, challenge = item) { openEntry, addEntry ->
        ChallengeContent(data, item, change, back, copyMarkdown, modifier, openEntry, addEntry)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChallengeContent(
    data: Workspace,
    item: ClinicalChallenge,
    change: ChangeWorkspace,
    back: () -> Unit,
    copyMarkdown: (String) -> Unit,
    modifier: Modifier,
    openEntry: (String) -> Unit,
    addEntry: () -> Unit,
) {
    var actionId by rememberSaveable(item.id) { mutableStateOf<String?>(null) }
    val tabsState = rememberSaveableStateHolder()
    val actions = data.challengeActions(item.id)
    val action = actions.find { it.id == actionId }
    if (action != null) {
        key(action.id) {
            ActionScreen(data, item, action, change, { actionId = null }, modifier)
        }
        return
    }
    tabsState.SaveableStateProvider(item.id) {
        NoteEditorHost(data, NoteOwner(item.caseId, item.id), change, modifier) { notes, openNote ->
            var tab by rememberSaveable { mutableStateOf(ChallengeTab.ACTIONS) }
            var title by rememberSaveable(item.title) { mutableStateOf(item.title) }
            var horizon by rememberSaveable(item.horizon) { mutableStateOf(item.horizon) }
            var status by rememberSaveable(item.status) { mutableStateOf(item.status) }
            var immediate by rememberSaveable(item.immediate) { mutableStateOf(item.immediate) }
            var response by rememberSaveable(item.response) { mutableStateOf(item.response) }
            var preview by rememberSaveable { mutableStateOf(item.response.isNotBlank()) }
            var model by rememberSaveable(item.situationModel) { mutableStateOf(item.situationModel.orEmpty()) }
            var modelPreview by rememberSaveable { mutableStateOf(model.isNotBlank()) }
            var reviewAt by rememberSaveable(item.reviewAt) { mutableStateOf(item.reviewAt) }
            var prompt by rememberSaveable { mutableStateOf<String?>(null) }
            val tabState = rememberSaveableStateHolder()
            val draft = item.copy(
                title = title, horizon = horizon, status = status, immediate = immediate,
                situationModel = model.takeUnless { it.isBlank() },
                response = response, reviewAt = reviewAt,
            )
            val changed = draft != item
            val focus = LocalFocusManager.current
            val goBack = { if (changed) prompt = "discard" else back() }
            BackHandler(onBack = goBack)
            when (prompt) {
                "discard" -> Confirm("Вийти без збереження?", "Зміни виклику буде втрачено.", "Вийти", { prompt = null }, back)
                "delete" -> Confirm("Видалити виклик?", "Виклик, його заходи та нотатки буде видалено.", "Видалити", { prompt = null }) {
                    change({ it.deleteChallenge(item.id) }, back)
                }
                "defer" -> DeferDialog(dismiss = { prompt = null }) { until ->
                    change({ it.editChallenge(item.id) { challenge -> challenge.copy(deferredUntil = until) } }, back)
                }
            }
            Column(modifier) {
                EditorTopBar("Виклик", goBack) {
                    TextButton(onClick = {
                        copyMarkdown(data.exportMarkdown(draft.copy(title = title.trim().ifBlank { item.title })))
                    }) { Text("Копіювати MD", color = Mint) }
                }
                SecondaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
                    ChallengeTab.entries.forEach { choice ->
                        Tab(
                            selected = tab == choice,
                            onClick = {
                                if (tab != choice) focus.clearFocus()
                                tab = choice
                            },
                            text = { Text(choice.label, maxLines = 1) },
                        )
                    }
                }
                if (tab == ChallengeTab.ACTIONS) {
                    tabState.SaveableStateProvider("actions") {
                        ActionsTab(item.id, actions, change, open = { actionId = it }, modifier = Modifier.weight(1f))
                    }
                } else key(tab) {
                    LazyColumn(
                        Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        when (tab) {
                            ChallengeTab.MODEL -> item("model") {
                                ChallengeMarkdown("Модель ситуації", model, modelPreview, { modelPreview = !modelPreview }) {
                                    model = it
                                }
                            }
                            ChallengeTab.NOTES -> {
                                noteRows(notes, openNote)
                                challengeJournalRows(data, item, change, copyMarkdown, openEntry, addEntry)
                            }
                            ChallengeTab.RESPONSE -> item("response") {
                                ChallengeMarkdown("Відповідь", response, preview, { preview = !preview }) { response = it }
                            }
                            ChallengeTab.DETAILS -> item("details") {
                                ChallengeDetails(item, draft, changed, edit = {
                                    title = it.title
                                    horizon = it.horizon
                                    status = it.status
                                    immediate = it.immediate
                                    reviewAt = it.reviewAt
                                }, resume = {
                                    change({ it.editChallenge(item.id) { challenge -> challenge.copy(deferredUntil = null) } }, {})
                                }, defer = { prompt = "defer" }, delete = { prompt = "delete" })
                            }
                            ChallengeTab.ACTIONS -> Unit
                        }
                    }
                }
                if (changed) {
                    Surface(tonalElevation = 3.dp) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Є незбережені зміни", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            Button(enabled = title.isNotBlank(), onClick = {
                                change({ it.editChallenge(item.id) { current ->
                                    current.copy(
                                        title = draft.title, horizon = draft.horizon, status = draft.status,
                                        situationModel = draft.situationModel,
                                        immediate = draft.immediate, response = draft.response, reviewAt = draft.reviewAt,
                                    )
                                } }, { focus.clearFocus() })
                            }) { Text("Зберегти") }
                        }
                    }
                }
            }
        }
    }
}
