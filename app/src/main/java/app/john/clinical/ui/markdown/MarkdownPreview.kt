package app.john.clinical.ui.markdown

import android.text.Spanned
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MarkdownPreview(
    source: String,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    highlightTags: Boolean = false,
    journalSyntax: Int? = null,
    visibleBlocks: List<Int> = emptyList(),
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val textSize = MaterialTheme.typography.bodyLarge.fontSize.value
    val primary = colors.primary.toArgb()
    val outline = colors.outline.toArgb()
    val onPrimary = colors.onPrimary.toArgb()
    val onSurface = colors.onSurface.toArgb()
    val codeBackground = colors.surfaceVariant.toArgb()
    val markwon = remember(context, primary, outline, onPrimary, onSurface, codeBackground) {
        Markwon.builder(context)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TablePlugin.create(context))
            .usePlugin(TaskListPlugin.create(primary, outline, onPrimary))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder.linkColor(primary)
                        .codeTextColor(onSurface)
                        .codeBackgroundColor(codeBackground)
                        .blockQuoteColor(outline)
                }
            })
            .build()
    }
    val rendered by produceState<Spanned?>(null, markwon, source, highlightTags, journalSyntax, colors, visibleBlocks) {
        value = withContext(Dispatchers.Default) {
            val body = if (journalSyntax == null) markwon.toMarkdown(source)
            else markwon.renderJournal(source, journalSyntax, colors, visibleBlocks)
            android.text.SpannableString(body).apply {
                if (highlightTags) app.john.clinical.model.journalTag.findAll(this).forEach { match ->
                    val start = match.range.first
                    val end = match.range.last + 1
                    setSpan(android.text.style.ForegroundColorSpan(primary), start, end, 33)
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, end, 33)
                }
            }
        }
    }
    AndroidView(
        factory = { TextView(it) },
        modifier = modifier,
        update = {
            if (it.isTextSelectable != interactive) {
                it.setTextIsSelectable(interactive)
                it.tag = null
            }
            it.setTextColor(onSurface)
            it.textSize = textSize
            val preview = rendered
            if (preview != null && it.tag !== preview) {
                markwon.setParsedMarkdown(it, preview)
                it.tag = preview
            }
            if (!interactive) {
                it.movementMethod = null
                it.isClickable = false
                it.isLongClickable = false
                it.isFocusable = false
            }
        },
    )
}
