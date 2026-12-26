package app.john.clinical.ui.board

import app.john.clinical.BuildConfig
import androidx.compose.runtime.saveable.rememberSaveable

import app.john.clinical.ui.Pine
import app.john.clinical.ui.Mint
import app.john.clinical.model.*

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.ui.res.painterResource
import app.john.clinical.R
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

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
internal fun CaseTopBar(
    title: String,
    close: () -> Unit,
    edit: () -> Unit,
    export: () -> Unit,
    openNotes: () -> Unit,
    openJournal: () -> Unit,
    openSituation: () -> Unit,
    themeLabel: String,
    toggleTheme: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var about by rememberSaveable { mutableStateOf(false) }
    if (about) AboutDialog { about = false }
    Row(
        Modifier.fillMaxWidth().background(Pine).statusBarsPadding().heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).semantics { heading() },
            color = Color.White, style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = close) { Icon(Icons.Default.Close, "Закрити кейс", tint = Mint) }
        SituationButton(openSituation)
        IconButton(onClick = openJournal) { Icon(painterResource(R.drawable.ic_journal), "Журнал кейсу", tint = Mint) }
        Box {
            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Дії кейсу", tint = Mint) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Редагувати кейс") }, onClick = {
                    menuOpen = false
                    edit()
                })
                DropdownMenuItem(text = { Text("Нотатки кейсу") }, onClick = {
                    menuOpen = false
                    openNotes()
                })
                DropdownMenuItem(text = { Text("Експорт Markdown") }, onClick = {
                    menuOpen = false
                    export()
                })
                DropdownMenuItem(text = { Text(themeLabel) }, onClick = {
                    menuOpen = false
                    toggleTheme()
                })
                DropdownMenuItem(text = { Text("Про застосунок") }, onClick = {
                    menuOpen = false
                    about = true
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HorizonFilter(selected: Horizon?, select: (Horizon?) -> Unit) {
    val filters = listOf(null) + Horizon.entries
    SingleChoiceSegmentedButtonRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { contentDescription = "Фільтр за горизонтом" },
    ) {
        filters.forEachIndexed { index, horizon ->
            SegmentedButton(
                selected = selected == horizon,
                onClick = { select(horizon) },
                shape = SegmentedButtonDefaults.itemShape(index, filters.size),
                icon = {},
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(horizon?.label ?: "Всі", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ChallengeComposer(
    title: String,
    editTitle: (String) -> Unit,
    horizon: Horizon,
    selectHorizon: (Horizon) -> Unit,
    add: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface, tonalElevation = 3.dp) {
        Column {
            HorizontalDivider(color = colors.outlineVariant)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BasicTextField(
                    value = title,
                    onValueChange = editTitle,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .semantics { contentDescription = "Назва нового виклику" },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    singleLine = true,
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    decorationBox = { field ->
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .background(colors.surfaceVariant, MaterialTheme.shapes.medium)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (title.isEmpty()) Text("Назва нового виклику", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            field()
                        }
                    },
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        TextButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.heightIn(min = 48.dp).semantics {
                                contentDescription = "Горизонт нового виклику, ${horizon.label}"
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text("Горизонт · ${horizon.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            Horizon.entries.forEach { item ->
                                DropdownMenuItem(text = { Text(item.label) }, onClick = {
                                    menuOpen = false
                                    selectHorizon(item)
                                })
                            }
                        }
                    }
                    Button(onClick = add, enabled = title.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Додати")
                    }
                }
            }
        }
    }
}

@Composable
internal fun SituationButton(openSituation: () -> Unit) {
    IconButton(onClick = openSituation) {
        Canvas(Modifier.size(24.dp).semantics { contentDescription = "Модель ситуації" }) {
            val top = Offset(size.width / 2, size.height * 0.2f)
            val left = Offset(size.width * 0.2f, size.height * 0.8f)
            val right = Offset(size.width * 0.8f, left.y)
            drawLine(Mint, top, left, 2.dp.toPx())
            drawLine(Mint, top, right, 2.dp.toPx())
            drawLine(Mint, left, right, 2.dp.toPx())
            listOf(top, left, right).forEach { drawCircle(Mint, 4.dp.toPx(), it) }
        }
    }
}
