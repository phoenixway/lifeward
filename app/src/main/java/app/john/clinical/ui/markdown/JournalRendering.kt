package app.john.clinical.ui.markdown

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import app.john.clinical.markdown.journalSections
import app.john.clinical.model.JournalAccent
import io.noties.markwon.Markwon

internal fun Markwon.renderJournal(source: String, version: Int, colors: ColorScheme): Spanned {
    val result = SpannableStringBuilder()
    val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    for (section in journalSections(source, version)) {
        val body = toMarkdown(section.markdown)
        val type = section.type
        if (result.isNotEmpty()) result.append('\n')
        if (type == null) {
            result.append(body)
            continue
        }
        val color = when (type.accent) {
            JournalAccent.NEUTRAL -> colors.onSurfaceVariant
            JournalAccent.PRIMARY -> colors.primary
            JournalAccent.SECONDARY -> colors.secondary
            JournalAccent.TERTIARY -> colors.tertiary
            JournalAccent.ALERT -> colors.error
        }.toArgb()
        val start = result.length
        result.append(type.label).append(" ·")
        result.setSpan(ForegroundColorSpan(color), start, result.length, flags)
        result.setSpan(StyleSpan(Typeface.BOLD), start, result.length, flags)
        result.setSpan(RelativeSizeSpan(0.9f), start, result.length, flags)
        if (body.isNotEmpty()) {
            val separate = section.multiline || body.getSpans(0, body.length, LeadingMarginSpan::class.java).isNotEmpty()
            result.append(if (separate) '\n' else ' ').append(body)
        }
    }
    return result
}
