package app.john.clinical.ui.challenge

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime

@Composable
internal fun DeferDialog(dismiss: () -> Unit, select: (Long?, String?) -> Unit) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var condition by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Відкласти виклик") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(condition, { condition = it.take(240) }, label = { Text("Повернути, якщо…") }, maxLines = 3)
                Text("Умову перевіряєте вручну. Якщо задано час, виклик повернеться і за часом.")
                TextButton(onClick = { selected = System.currentTimeMillis() + 3_600_000 }) { Text("На годину") }
                TextButton(onClick = { selected = System.currentTimeMillis() + 86_400_000 }) { Text("На 24 години") }
                OutlinedButton(onClick = { pickDateTime(context, selected, true) { selected = it } }) {
                    Text(selected?.let(::formatDate) ?: "Вибрати дату й час")
                }
                if (selected != null) TextButton(onClick = { selected = null }) { Text("Прибрати час") }
                if (selected != null && selected!! <= System.currentTimeMillis()) {
                    Text("Виберіть час у майбутньому", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Скасувати") } },
        confirmButton = {
            val until = selected
            TextButton(onClick = { if (until == null || until > System.currentTimeMillis()) select(until, condition.trim().ifEmpty { null }) },
                enabled = if (until == null) condition.isNotBlank() else until > System.currentTimeMillis()) { Text("Відкласти") }
        },
    )
}
