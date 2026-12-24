package app.john.clinical

import app.john.clinical.model.*
import app.john.clinical.markdown.exportMarkdown
import app.john.clinical.data.ClinicalViewModel
import app.john.clinical.ui.Dark
import app.john.clinical.ui.Light
import app.john.clinical.ui.WorkspaceScreen

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        setContent { JohnApp() }
    }
}

internal typealias ChangeWorkspace = ((Workspace) -> Workspace, () -> Unit) -> Unit

@Composable
private fun JohnApp(model: ClinicalViewModel = viewModel()) {
    val state by model.ui.collectAsState()
    val workspace = state.workspace
    val dark = when (workspace?.theme) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        else -> isSystemInDarkTheme()
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportChoiceId by rememberSaveable { mutableStateOf<String?>(null) }
    var documentCaseId by rememberSaveable { mutableStateOf<String?>(null) }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val case = workspace?.cases?.find { it.id == documentCaseId }
        documentCaseId = null
        if (uri != null && case != null) {
            val markdown = workspace.exportMarkdown(case)
            scope.launch {
                val success = withContext(Dispatchers.IO) {
                    runCatching {
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                            it.write(markdown.toByteArray(Charsets.UTF_8))
                        }
                    }.isSuccess
                }
                model.message(if (success) "Кейс експортовано" else "Не вдалося записати Markdown.")
            }
        }
    }
    val copyMarkdown: (String) -> Unit = { markdown ->
        val copied = runCatching {
            val clip = ClipData.newPlainText("John App · Markdown", markdown)
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
            checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        }.isSuccess
        model.message(if (copied) "Markdown скопійовано" else "Не вдалося скопіювати Markdown.")
    }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        if (workspace != null) {
            snackbar.showSnackbar(message)
            model.message(null)
        }
    }

    MaterialTheme(colorScheme = if (dark) Dark else Light) {
        val exportCase = workspace?.cases?.find { it.id == exportChoiceId }
        if (workspace != null && exportCase != null) {
            CaseExportDialog(
                dismiss = { exportChoiceId = null },
                copy = {
                    exportChoiceId = null
                    copyMarkdown(workspace.exportMarkdown(exportCase))
                },
                saveFile = {
                    exportChoiceId = null
                    documentCaseId = exportCase.id
                    createDocument.launch("john-app-case.md")
                },
            )
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            contentWindowInsets = WindowInsets(0),
        ) { padding ->
            if (workspace == null) {
                Column(
                    Modifier.fillMaxSize().padding(padding),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (state.loading) CircularProgressIndicator()
                    else {
                        Text(state.message.orEmpty(), Modifier.padding(16.dp))
                        Button(onClick = model::load) { Text("Спробувати знову") }
                    }
                }
            } else {
                WorkspaceScreen(
                    workspace, dark, model::change, export = { exportChoiceId = it.id },
                    copyMarkdown = copyMarkdown, modifier = Modifier.padding(padding),
                )
            }
        }
    }
}

@Composable
private fun CaseExportDialog(dismiss: () -> Unit, copy: () -> Unit, saveFile: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Експорт Markdown") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(onClick = copy, modifier = Modifier.fillMaxWidth()) {
                    Text("Копіювати в буфер")
                }
                OutlinedButton(onClick = saveFile, modifier = Modifier.fillMaxWidth()) {
                    Text("Зберегти у файл")
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Скасувати") } },
    )
}
