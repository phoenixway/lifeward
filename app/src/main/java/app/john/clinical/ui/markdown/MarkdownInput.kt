package app.john.clinical.ui.markdown

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import io.noties.markwon.Markwon
import io.noties.markwon.editor.MarkwonEditor
import io.noties.markwon.editor.MarkwonEditorTextWatcher
import java.util.concurrent.Executors

@Composable
internal fun MarkdownInput(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    suggestions: List<String>? = null,
    fillHeight: Boolean = false,
    showToolbar: Boolean = true,
    journalPreview: Boolean? = null,
    journalSyntax: Int? = null,
    togglePreview: (() -> Unit)? = null,
) {
    val currentValue by rememberUpdatedState(value)
    val currentOnChange by rememberUpdatedState(onChange)
    val context = LocalContext.current
    val editor = remember(context) { MarkwonEditor.create(Markwon.create(context)) }
    val colors = MaterialTheme.colorScheme
    val textSize = MaterialTheme.typography.bodyLarge.fontSize.value
    var field by remember { mutableStateOf<EditText?>(null) }

    Column(modifier) {
        if (showToolbar && journalPreview == null) MarkdownToolbar(enabled = field != null) { format ->
            field?.let { format.applyTo(it) }
        }
        var selectionStart by rememberSaveable { mutableIntStateOf(-1) }
        var selectionEnd by rememberSaveable { mutableIntStateOf(-1) }
        var scroll by rememberSaveable { mutableIntStateOf(0) }
        var cursor by remember { mutableIntStateOf(-1) }
        val token = if (suggestions != null && cursor in 1..value.length) {
            app.john.clinical.model.journalTag.findAll(value.substring(0, cursor) + "x")
                .lastOrNull()?.takeIf { it.range.last == cursor }
        } else null
        if (journalPreview != true && token != null && suggestions != null) {
            val start = token.range.first
            val end = cursor
            app.john.clinical.ui.journal.TagCloud(suggestions, value.substring(start + 1, end)) { tag ->
                field?.text?.replace(start, end, "#$tag ")
            }
        }
        if (journalPreview == true) {
            MarkdownPreview(value.ifBlank { "Текст порожній" },
                Modifier.weight(1f).fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(12.dp),
                interactive = false, highlightTags = true, journalSyntax = journalSyntax)
        } else AndroidView(
            factory = { viewContext ->
                MarkdownEditText(viewContext, editor).apply {
                    selectionChanged = { cursor = it }
                    background = null
                    gravity = Gravity.TOP or Gravity.START
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    typeface = if (journalPreview == null) Typeface.MONOSPACE else Typeface.DEFAULT
                    hint = if (journalPreview == null) "Текст Markdown" else "Текст запису"
                    isVerticalScrollBarEnabled = true
                    val padding = (12 * resources.displayMetrics.density).toInt()
                    setPadding(padding, padding, padding, padding)
                    if (!fillHeight) {
                        minLines = 6
                        maxLines = 12
                    }
                    doAfterTextChanged { editable ->
                        val next = editable?.toString().orEmpty()
                        if (next != currentValue) currentOnChange(next)
                    }
                    field = this
                }
            },
            modifier = Modifier.fillMaxWidth().then(if (fillHeight) Modifier.weight(1f) else Modifier)
                .then(if (journalPreview == null) Modifier.border(1.dp, colors.outline, MaterialTheme.shapes.small) else Modifier),
            onRelease = MarkdownEditText::release,
            update = {
                it.setTextColor(colors.onSurface.toArgb())
                it.setHintTextColor(colors.onSurfaceVariant.toArgb())
                it.textSize = textSize
                if (it.text.toString() != value) {
                    val start = if (selectionStart >= 0) selectionStart else it.selectionStart
                    val end = if (selectionEnd >= 0) selectionEnd else it.selectionEnd
                    it.setText(value)
                    if (start < 0 || end < 0) it.setSelection(value.length)
                    else it.setSelection(start.coerceAtMost(value.length), end.coerceAtMost(value.length))
                    if (journalPreview != null && selectionStart >= 0) {
                        selectionStart = -1
                        selectionEnd = -1
                        val y = scroll
                        it.post { it.scrollTo(0, y) }
                    }
                }
            },
        )
        LaunchedEffect(journalPreview) { if (journalPreview == true) cursor = -1 }
        if (journalPreview != null) MarkdownToolbar(field != null, journalPreview, toggle = {
            if (!journalPreview) field?.let {
                selectionStart = it.selectionStart
                selectionEnd = it.selectionEnd
                scroll = it.scrollY
            }
            togglePreview?.invoke()
        }) { format ->
            field?.let { format.applyTo(it) }
        }
    }
}

private class MarkdownEditText(context: Context, editor: MarkwonEditor) : EditText(context) {
    var selectionChanged: ((Int) -> Unit)? = null

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        selectionChanged?.invoke(if (start == end) start else -1)
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val highlighter = MarkwonEditorTextWatcher.withPreRender(editor, executor, this)

    init {
        addTextChangedListener(highlighter)
    }

    fun release() {
        removeTextChangedListener(highlighter)
        executor.shutdownNow()
    }
}
