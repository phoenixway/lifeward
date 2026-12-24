package app.john.clinical.ui.components

import androidx.compose.material3.*
import androidx.compose.runtime.Composable

@Composable
internal fun Confirm(title: String, text: String, label: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(text) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Скасувати") } },
        confirmButton = {
            TextButton(onClick = confirm) { Text(label, color = MaterialTheme.colorScheme.error) }
        },
    )
}
