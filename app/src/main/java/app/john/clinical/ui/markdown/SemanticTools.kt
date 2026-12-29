package app.john.clinical.ui.markdown

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.Mint
import app.john.clinical.ui.Pine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RowScope.SemanticTools(
    text: String, cursor: Int, version: Int, apply: (JournalType, BlockInput) -> Unit,
) {
    var newBlock by rememberSaveable { mutableStateOf(false) }
    val active by produceState<JournalType?>(null, text, cursor, version) {
        delay(120)
        value = withContext(Dispatchers.Default) {
            val editing = JournalEditing(text, version)
            editing.active(cursor)?.let { editing.blocks[it].type } ?: JournalSyntax.plain
        }
    }
    Box(Modifier.size(48.dp).background(if (newBlock) Mint else Color.Transparent)
        .combinedClickable(onClick = { newBlock = !newBlock })
        .semantics { contentDescription = "Новий блок після поточного"; selected = newBlock },
        contentAlignment = Alignment.Center) {
        Text(if (newBlock) "Новий" else "＋", color = if (newBlock) Pine else Mint,
            style = if (newBlock) MaterialTheme.typography.labelSmall else MaterialTheme.typography.titleLarge)
    }
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
        for (type in JournalSyntax.toolsFor(version)) {
            val current = !newBlock && active == type
            val mode = if (newBlock) BlockInput.NEW else BlockInput.APPLY
            val label = if (type.id == JournalSyntax.TEXT_OBSERVATION) "Спост." else if (type.quick && type.label.length > 6) type.label.take(3) + "." else type.label
            Box(Modifier.height(48.dp).widthIn(min = 48.dp)
                .background(if (current) Mint else Color.Transparent)
                .combinedClickable(
                    onLongClickLabel = "Додати багаторядковий блок",
                    onLongClick = if (type == JournalSyntax.plain) null else ({
                        apply(type, BlockInput.MULTILINE)
                        newBlock = false
                    }),
                    onClick = { apply(type, mode); newBlock = false },
                ).semantics { contentDescription = type.label; selected = current }
                .padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                Text(label, color = if (current) Pine else Mint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
