package app.john.clinical.ui

import app.john.clinical.BuildConfig
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.board.BoardScreen
import app.john.clinical.ui.cases.CaseEditor
import app.john.clinical.ui.cases.CasesScreen
import app.john.clinical.ui.challenge.ChallengeScreen
import app.john.clinical.ui.journal.*
import app.john.clinical.ui.notes.CaseNotesScreen
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun WorkspaceScreen(
    workspace: Workspace,
    dark: Boolean,
    change: ChangeWorkspace,
    export: (ClinicalCase) -> Unit,
    backup: () -> Unit,
    copyMarkdown: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var casesOpen by rememberSaveable { mutableStateOf(false) }
    var challengeId by rememberSaveable { mutableStateOf<String?>(null) }
    var caseDialog by rememberSaveable { mutableStateOf<String?>(null) }
    var notesCaseId by rememberSaveable { mutableStateOf<String?>(null) }
    var journalCaseId by rememberSaveable { mutableStateOf<String?>(null) }
    val notesCase = workspace.cases.find { it.id == notesCaseId }
    val journalCase = workspace.cases.find { it.id == journalCaseId }
    var situationId by rememberSaveable { mutableStateOf<String?>(null) }
    val situation = workspace.cases.find { it.id == situationId }
    val casePageOpen = situation != null || notesCase != null || journalCase != null
    val openNotes: (ClinicalCase) -> Unit = { notesCaseId = it.id }
    val active = workspace.activeCase
    val challenge = workspace.challenges.find { it.id == challengeId && it.caseId == active?.id }
    val showCases = { casesOpen = true }
    val toggleTheme = { change({ it.copy(theme = if (dark) ThemeMode.LIGHT else ThemeMode.DARK) }, {}) }
    val caseScreenOpen = active != null && challenge == null && !casesOpen
    val screenState = rememberSaveableStateHolder()
    BackHandler(caseScreenOpen && !casePageOpen, onBack = showCases)
    BackHandler(casesOpen && challenge == null && !casePageOpen) { casesOpen = false }

    if (caseDialog != null) {
        val case = workspace.cases.find { it.id == caseDialog }
        CaseEditor(
            case = case,
            dismiss = { caseDialog = null },
            save = { patient, notes ->
                change({ data ->
                    if (case == null) data.addCase(patient, notes) else data.editCase(case.id, patient, notes)
                }, {
                    caseDialog = null
                    if (case == null) casesOpen = false
                })
            },
            archive = {
                if (case != null) change({ it.archiveCase(case.id) }, { caseDialog = null })
            },
        )
    }

    Column(modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        if (!caseScreenOpen && challenge == null && !casePageOpen) {
            BrandBar(dark, if (casesOpen) null else showCases, toggleTheme, backup)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val page = Modifier.widthIn(max = 640.dp).fillMaxSize()
            when {
                journalCase != null -> JournalScreen(workspace, journalCase, change, { journalCaseId = null }, copyMarkdown, page)
                notesCase != null -> CaseNotesScreen(workspace, notesCase, change, { notesCaseId = null }, page)
                challenge != null -> ChallengeScreen(
                    workspace, challenge, change, back = { challengeId = null },
                    copyMarkdown = copyMarkdown, modifier = page,
                )
                casesOpen -> screenState.SaveableStateProvider("cases") {
                    CasesScreen(
                        workspace, change, export, copyMarkdown, newCase = { caseDialog = "" },
                        edit = { caseDialog = it.id }, openNotes = openNotes, back = { casesOpen = false }, modifier = page,
                    )
                }
                active != null -> screenState.SaveableStateProvider(active.id) {
                    JournalEditorHost(workspace, active.id, change, page, copyMarkdown) { journal, addEntry ->
                        if (situation != null && situation.id == active.id) {
                            DocumentEditor(journal, active.modelSubject(), emptyList()) { situationId = null }
                        }
                        var observe by rememberSaveable { mutableStateOf(false) }
                        var trends by rememberSaveable { mutableStateOf(false) }
                        if (trends) TrendsPage(journal) { trends = false }
                        if (observe) ObservationHub(journal) { observe = false }
                        BoardScreen(
                            workspace, active, change, copyMarkdown, open = { challengeId = it.id },
                            close = showCases, edit = { caseDialog = active.id }, export = { export(active) },
                            openNotes = { openNotes(active) },
                            openSituation = { situationId = active.id },
                            openJournal = { journalCaseId = active.id },
                            addEntry = addEntry, observe = { observe = true }, trends = { trends = true }, modifier = page,
                        )
                    }
                }
                else -> Column(
                    page.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text("Немає активного кейсу", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { caseDialog = "" }) { Icon(Icons.Default.Add, null); Text("Створити кейс") }
                }
            }
        }
    }
}

@Composable
private fun AboutDialog(dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Про John App") },
        text = { Text("Версія ${BuildConfig.VERSION_NAME}") },
        confirmButton = { TextButton(onClick = dismiss) { Text("Закрити") } },
    )
}

@Composable
private fun BrandBar(dark: Boolean, cases: (() -> Unit)?, theme: () -> Unit, backup: () -> Unit) {
    var about by rememberSaveable { mutableStateOf(false) }
    if (about) AboutDialog { about = false }
    Box(Modifier.fillMaxWidth().background(Pine).statusBarsPadding(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp).height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("John App", Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold)
            if (cases != null) IconButton(onClick = cases) { Icon(Icons.AutoMirrored.Filled.List, "Кейси", tint = Mint) }
            Box {
                var expanded by remember { mutableStateOf(false) }
                IconButton(onClick = { expanded = true }) {
                    Icon(Icons.Default.MoreVert, "Меню застосунку", tint = Mint)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(
                        text = { Text(if (dark) "Світла тема" else "Темна тема") },
                        onClick = {
                            expanded = false
                            theme()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Дані") },
                        onClick = {
                            expanded = false
                            backup()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Про застосунок") },
                        onClick = {
                            expanded = false
                            about = true
                        },
                    )
                }
            }
        }
    }
}

