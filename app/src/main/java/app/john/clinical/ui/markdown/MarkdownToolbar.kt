package app.john.clinical.ui.markdown

import android.widget.EditText
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
internal fun MarkdownToolbar(enabled: Boolean, apply: (MarkdownFormat) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        MarkdownFormat.entries.forEach { command ->
            TextButton(onClick = { apply(command) }, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text(
                    command.symbol,
                    Modifier.clearAndSetSemantics { contentDescription = command.label },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (command == MarkdownFormat.BOLD) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
