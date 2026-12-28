package app.john.clinical.ui.markdown

import android.widget.EditText
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.Canvas
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.background
import app.john.clinical.ui.Pine
import app.john.clinical.ui.Mint
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal enum class MarkdownFormat(val symbol: String, val label: String, private val prefix: String, private val suffix: String = "") {
    HEADING("H", "Заголовок", "## "),
    BOLD("B", "Жирний текст", "**", "**"),
    ITALIC("I", "Курсив", "_", "_"),
    LIST("•", "Елемент списку", "- "),
    TASK("☐", "Пункт чекліста", "- [ ] "),
    LINK("↗", "Посилання", "[", "]()");

    fun applyTo(field: EditText) {
        val text = field.text
        val start = minOf(field.selectionStart, field.selectionEnd).takeIf { it >= 0 } ?: text.length
        val end = maxOf(field.selectionStart, field.selectionEnd).coerceAtLeast(start)
        field.requestFocus()
        when (this) {
            HEADING, LIST, TASK -> {
                val lineStart = text.toString().lastIndexOf('\n', start - 1) + 1
                text.insert(lineStart, prefix)
                field.setSelection(start + prefix.length, end + prefix.length)
            }
            BOLD, ITALIC, LINK -> {
                val selected = text.subSequence(start, end).toString()
                text.replace(start, end, prefix + selected + suffix)
                if (this == LINK && selected.isNotEmpty()) {
                    field.setSelection(end + 3)
                } else {
                    field.setSelection(start + prefix.length, end + prefix.length)
                }
            }
        }
    }
}

@Composable
internal fun MarkdownToolbar(
    enabled: Boolean,
    preview: Boolean = false,
    toggle: (() -> Unit)? = null,
    semanticTools: (@Composable RowScope.() -> Unit)? = null,
    apply: (MarkdownFormat) -> Unit,
) {
    Row(if (toggle == null) Modifier else Modifier.fillMaxWidth().background(Pine)) {
        var semantic by rememberSaveable { mutableStateOf(true) }
        if (semanticTools != null && !preview) {
            TextButton(onClick = { semantic = !semantic }, modifier = Modifier.width(48.dp),
                contentPadding = PaddingValues(0.dp)) {
                Text(if (semantic) "MD" else "Блоки", color = Mint, style = MaterialTheme.typography.labelMedium)
            }
        }
        val commands = if (toggle == null) Modifier.fillMaxWidth() else Modifier.weight(1f)
        if (semanticTools != null && semantic && !preview) semanticTools()
        else Row(commands.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MarkdownFormat.entries.forEach { command ->
                TextButton(
                    onClick = { apply(command) },
                    enabled = enabled && !preview,
                    modifier = if (toggle == null) Modifier else Modifier.width(44.dp),
                    contentPadding = PaddingValues(horizontal = if (toggle == null) 10.dp else 0.dp),
                ) {
                    Text(
                        command.symbol,
                        Modifier.clearAndSetSemantics { contentDescription = command.label },
                        color = if (toggle == null) androidx.compose.ui.graphics.Color.Unspecified
                            else if (preview) Mint.copy(alpha = 0.45f) else Mint,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (command == MarkdownFormat.BOLD) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        if (toggle != null) IconButton(onClick = toggle) {
            if (preview) Icon(Icons.Default.Edit, "Редагувати", tint = Mint)
            else Canvas(Modifier.size(22.dp, 14.dp).semantics { contentDescription = "Перегляд" }) {
                drawOval(Mint, style = Stroke(1.5.dp.toPx()))
                drawCircle(Mint, radius = 3.dp.toPx())
            }
        }
    }
}
