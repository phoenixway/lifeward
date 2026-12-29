package app.john.clinical.ui.markdown

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.Toast
import android.view.inputmethod.InputMethodManager
import app.john.clinical.model.*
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
    initialPosition: Int? = null,
    positioned: () -> Unit = {},
    semanticChange: ((JournalEdit) -> Unit)? = null,
    togglePreview: (() -> Unit)? = null,
) {
    val currentSemanticChange by rememberUpdatedState(semanticChange)
    val currentOnChange by rememberUpdatedState(onChange)
    val context = LocalContext.current
    val editor = remember(context) { MarkwonEditor.create(Markwon.create(context)) }
    val colors = MaterialTheme.colorScheme
    val textSize = MaterialTheme.typography.bodyLarge.fontSize.value
    var field by remember { mutableStateOf<MarkdownEditText?>(null) }

    Column(modifier) {
        if (showToolbar && journalPreview == null) MarkdownToolbar(enabled = field != null) { format ->
            field?.let { format.applyTo(it) }
        }
        var savedStart by rememberSaveable { mutableIntStateOf(-1) }
        var savedEnd by rememberSaveable { mutableIntStateOf(-1) }
        var scroll by rememberSaveable { mutableIntStateOf(0) }
        var cursor by remember { mutableIntStateOf(-1) }
        LaunchedEffect(field, initialPosition) {
            val view = field ?: return@LaunchedEffect
            val position = initialPosition ?: return@LaunchedEffect
            view.requestFocus()
            view.setSelection(position.coerceIn(0, view.length()))
            view.post {
                view.bringPointIntoView(view.selectionStart.coerceAtLeast(0))
                context.getSystemService(InputMethodManager::class.java)?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
            }
            positioned()
        }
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
                    binding = true
                    selectionChanged = { start, end ->
                        cursor = if (start == end) start else -1
                        if (!binding && journalPreview != null && start >= 0 && end >= 0) {
                            savedStart = start
                            savedEnd = end
                        }
                    }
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
                        if (!binding) {
                            val edit = semanticEdit
                            if (edit != null && next == edit.text) currentSemanticChange?.invoke(edit)
                            else currentOnChange(next)
                        }
                    }
                    binding = false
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
                    val start = if (savedStart >= 0) savedStart else it.selectionStart
                    val end = if (savedEnd >= 0) savedEnd else it.selectionEnd
                    it.binding = true
                    it.setText(value)
                    if (start < 0 || end < 0) it.setSelection(value.length)
                    else it.setSelection(start.coerceAtMost(value.length), end.coerceAtMost(value.length))
                    it.binding = false
                    if (journalPreview != null && savedStart >= 0 && initialPosition == null) {
                        val y = scroll
                        it.post { it.scrollTo(0, y) }
                    }
                }
            },
        )
        LaunchedEffect(journalPreview) { if (journalPreview == true) cursor = -1 }
        val tools: (@Composable RowScope.() -> Unit)? =
            if (journalSyntax == null || journalSyntax == JournalSyntax.LEGACY || semanticChange == null) null else ({
                SemanticTools(value, cursor, journalSyntax) { type, mode -> field?.applyBlock(type, mode, journalSyntax) }
            })
        if (journalPreview != null) MarkdownToolbar(field != null, journalPreview, semanticTools = tools, toggle = {
            if (!journalPreview) field?.let {
                savedStart = it.selectionStart
                savedEnd = it.selectionEnd
                scroll = it.scrollY
            }
            togglePreview?.invoke()
        }) { format ->
            field?.let { format.applyTo(it) }
        }
    }
}

private class MarkdownEditText(context: Context, editor: MarkwonEditor) : EditText(context) {
    var binding = false
    var semanticEdit: JournalEdit? = null
    var selectionChanged: ((Int, Int) -> Unit)? = null

    fun applyBlock(type: JournalType, mode: BlockInput, version: Int) {
        requestFocus()
        val before = text.toString()
        val edit = JournalEditing(before, version).apply(type, selectionStart, selectionEnd, mode)
        if (edit == null) {
            Toast.makeText(context, "Перевірте межі виділення та розмітку коду.", Toast.LENGTH_SHORT).show()
            return
        }
        if (edit.text == before) return
        val prefix = before.commonPrefixWith(edit.text).length
        val suffix = before.drop(prefix).commonSuffixWith(edit.text.drop(prefix)).length
        beginBatchEdit()
        try {
            semanticEdit = edit
            text.replace(prefix, before.length - suffix, edit.text, prefix, edit.text.length - suffix)
            setSelection(edit.start, edit.end)
        } finally {
            semanticEdit = null
            endBatchEdit()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (isFocused && h < oldh) post { if (selectionEnd >= 0) bringPointIntoView(selectionEnd) }
    }

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        selectionChanged?.invoke(start, end)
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
