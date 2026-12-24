package app.john.clinical.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal fun pickDateTime(context: Context, selected: Long?, future: Boolean, select: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(selected ?: System.currentTimeMillis() + 3_600_000).atZone(zone)
    DatePickerDialog(context, { _, year, month, day ->
        TimePickerDialog(context, { _, hour, minute ->
            select(LocalDate.of(year, month + 1, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli())
        }, start.hour, start.minute, true).show()
    }, start.year, start.monthValue - 1, start.dayOfMonth).apply {
        if (future) datePicker.minDate = System.currentTimeMillis()
    }.show()
}
