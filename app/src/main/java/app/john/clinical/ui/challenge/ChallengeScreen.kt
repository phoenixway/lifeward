package app.john.clinical.ui.challenge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Info
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.john.clinical.ui.journal.*
import app.john.clinical.ui.notes.NoteEditorHost
import app.john.clinical.ui.notes.noteRows

private enum class ChallengeTab(val label: String) {
    DETAILS("Деталі"),
    MODEL("Модель ситуації"),
    STRATEGY("Стратегія"),
    ACTIONS("Заходи"),
}

@Composable
private fun ChallengeTabs(active: ChallengeTab, select: (ChallengeTab) -> Unit) {
    val style = MaterialTheme.typography.labelLarge
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val tabs = ChallengeTab.entries
    val widths = remember(measure, style, density) {
        tabs.associateWith { tab ->
            with(density) { measure.measure(tab.label, style, softWrap = false).size.width.toDp() + 44.dp }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = widths.values.reduce { total, width -> total + width } > maxWidth
        val slot = minOf(48.dp, maxWidth / (tabs.size + 2))
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val selected = tab == active
                val showLabel = selected || !compact
                val width = when {
                    !compact -> Modifier.weight(widths.getValue(tab).value)
                    selected -> Modifier.weight(1f)
                    else -> Modifier.width(slot)
                }
                val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    width.heightIn(min = 48.dp).selectable(selected, role = Role.Tab, onClick = { select(tab) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompositionLocalProvider(LocalContentColor provides color) {
                            ChallengeIcon(tab, if (showLabel) null else tab.label)
                            if (showLabel) Text(
                                tab.label, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (selected) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(color))
                }
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun ChallengeIcon(tab: ChallengeTab, description: String?) {
    val iconModifier = Modifier.size(22.dp)
    when (tab) {
        ChallengeTab.ACTIONS -> Icon(Icons.AutoMirrored.Filled.List, description, iconModifier)
        ChallengeTab.STRATEGY -> Icon(Icons.AutoMirrored.Filled.Send, description, iconModifier)
        ChallengeTab.DETAILS -> Icon(Icons.Default.Info, description, iconModifier)
        ChallengeTab.MODEL -> {
            val color = LocalContentColor.current
            Canvas(iconModifier.semantics { if (description != null) contentDescription = description }) {
                val top = Offset(center.x, size.height * 0.2f)
                val left = Offset(size.width * 0.2f, size.height * 0.8f)
                val right = Offset(size.width * 0.8f, left.y)
                drawLine(color, top, left, 1.5.dp.toPx())
                drawLine(color, top, right, 1.5.dp.toPx())
                drawLine(color, left, right, 1.5.dp.toPx())
                for (point in listOf(top, left, right)) drawCircle(color, 3.dp.toPx(), point)
            }
        }
    }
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
    JournalEditorHost(data, item.caseId, change, modifier, copyMarkdown, challenge = item) { openEntry, addEntry ->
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
    openEntry: JournalActions,
    addEntry: () -> Unit,
) {
    var actionId by rememberSaveable(item.id) { mutableStateOf<String?>(null) }
    val tabsState = rememberSaveableStateHolder()
    val actions = data.challengeActions(item.id)
    val action = actions.find { it.id == actionId }
    if (action != null) {
        key(action.id) {
            ActionScreen(data, item, action, change, { actionId = null }, modifier, openEntry)
        }
        return
    }
    tabsState.SaveableStateProvider(item.id) {
        NoteEditorHost(data, NoteOwner(item.caseId, item.id), change, modifier) { notes, openNote ->
            val context = LocalContext.current
            val preferences = remember(context) {
                context.getSharedPreferences("challenge-tabs", android.content.Context.MODE_PRIVATE)
            }
            var tab by remember(item.id) {
                val saved = preferences.getString(item.id, null)
                mutableStateOf(ChallengeTab.entries.find { it.name == saved } ?: ChallengeTab.DETAILS)
            }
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
                "delete" -> Confirm("Видалити виклик?", "Буде видалено виклик, заходи, виконання, історію моделей і стратегії, зв’язки та нотатки. Записи журналу залишаться.", "Видалити", { prompt = null }) {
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
                ChallengeTabs(tab) { choice ->
                    if (tab != choice) {
                        focus.clearFocus()
                        tab = choice
                        preferences.edit().putString(item.id, choice.name).apply()
                    }
                }
                if (tab == ChallengeTab.ACTIONS) {
                    tabState.SaveableStateProvider("actions") {
                        ActionsTab(openEntry, item.id, actions, change, open = { actionId = it }, modifier = Modifier.weight(1f))
                    }
                } else key(tab) {
                    LazyColumn(
                        Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        when (tab) {
                            ChallengeTab.MODEL -> item("model") {
                                DocumentAccess(openEntry, item.subject(SubjectKind.MODEL))
                                ChallengeMarkdown("Модель ситуації", model, modelPreview, { modelPreview = !modelPreview }) {
                                    model = it
                                }
                            }
                            ChallengeTab.STRATEGY -> item("response") {
                                DocumentAccess(openEntry, item.subject(SubjectKind.STRATEGY))
                                ChallengeMarkdown("Стратегія", response, preview, { preview = !preview }) { response = it }
                            }
                            ChallengeTab.DETAILS -> {
                                item("details") {
                                    RelatedMaterials(openEntry, item.subject())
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
                                noteRows(notes, openNote)
                                challengeJournalRows(data, item, copyMarkdown, openEntry, addEntry)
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
                                change({ require(item in it.challenges)
                                    it.editChallenge(item.id) { current ->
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
