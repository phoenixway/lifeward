package app.john.clinical.ui.markdown

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import app.john.clinical.markdown.journalSections
import app.john.clinical.markdown.parseLinkedSections
import app.john.clinical.model.JournalAccent
import app.john.clinical.model.JournalType
import io.noties.markwon.Markwon

internal fun Markwon.renderJournal(source: String, version: Int, colors: ColorScheme, visible: List<Int>): Spanned {
    val result = SpannableStringBuilder()
    val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    val sections = journalSections(source, version, visible)
    val linked = parseLinkedSections(sections, this::parse)
    for ((index, section) in sections.withIndex()) {
        val body = if (linked == null) toMarkdown(section.markdown) else render(linked[index])
        val type = section.type
        if (type == null && body.isEmpty()) continue
        if (result.isNotEmpty()) result.append('\n')
        if (type == null) {
            result.append(body)
            continue
        }
        val color = colors.accentColor(type).toArgb()
        val start = result.length
        result.append(type.label)
        if (!section.multiline && body.isNotEmpty()) result.append(" ·")
        result.setSpan(ForegroundColorSpan(color), start, result.length, flags)
        result.setSpan(StyleSpan(Typeface.BOLD), start, result.length, flags)
        result.setSpan(RelativeSizeSpan(0.9f), start, result.length, flags)
        if (body.isNotEmpty()) {
            val separate = section.multiline || body.getSpans(0, body.length, LeadingMarginSpan::class.java).isNotEmpty()
            result.append(if (separate) '\n' else ' ').append(body)
        }
        if (section.multiline) result.setSpan(QuoteSpan(color), start, result.length, flags)
    }
    return result
}

internal fun ColorScheme.accentColor(type: JournalType) = when (type.accent) {
    JournalAccent.NEUTRAL -> onSurfaceVariant
    JournalAccent.PRIMARY -> primary
    JournalAccent.SECONDARY -> secondary
    JournalAccent.TERTIARY -> tertiary
    JournalAccent.ALERT -> error
}
