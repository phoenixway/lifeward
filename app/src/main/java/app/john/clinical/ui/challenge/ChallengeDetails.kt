package app.john.clinical.ui.challenge

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.john.clinical.model.ClinicalChallenge
import app.john.clinical.model.Horizon
import app.john.clinical.model.Status
import app.john.clinical.ui.components.Choice
import app.john.clinical.ui.components.EntryField
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime

@Composable
internal fun ChallengeDetails(
    item: ClinicalChallenge,
    draft: ClinicalChallenge,
    changed: Boolean,
    edit: (ClinicalChallenge) -> Unit,
    resume: () -> Unit,
    defer: () -> Unit,
    delete: () -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        EntryField(draft.title, { edit(draft.copy(title = it.take(200))) }, "Назва", Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text("Горизонт", style = MaterialTheme.typography.labelLarge)
                Choice(draft.horizon, Horizon.entries, Horizon::label, "Горизонт реагування") { edit(draft.copy(horizon = it)) }
            }
            Column {
                Text("Статус", style = MaterialTheme.typography.labelLarge)
                Choice(draft.status, Status.entries, Status::label, "Статус виклику") { edit(draft.copy(status = it)) }
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(draft.immediate, role = Role.Checkbox, onValueChange = { edit(draft.copy(immediate = it)) }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = draft.immediate, onCheckedChange = null)
            Spacer(Modifier.width(10.dp))
            if (draft.immediate) Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error)
            Text("Негайне реагування", Modifier.padding(start = 6.dp))
        }
        Text("Наступний перегляд", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { pickDateTime(context, draft.reviewAt, false) { edit(draft.copy(reviewAt = it)) } }) {
                Icon(Icons.Default.DateRange, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(draft.reviewAt?.let(::formatDate) ?: "Встановити час")
            }
            if (draft.reviewAt != null) TextButton(onClick = { edit(draft.copy(reviewAt = null)) }) { Text("Очистити") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (n in listOf(5, 15, 30, 60)) TextButton(onClick = {
                edit(draft.copy(reviewAt = app.john.clinical.model.afterMinutes(System.currentTimeMillis(), n)))
            }) { Text("+$n хв") }
        }
        val waiting = item.isDeferred(System.currentTimeMillis())
        val deferred = item.deferredUntil?.takeIf { waiting }
        item.returnWhen?.let { Text("Повернути, якщо $it") }
        if (deferred != null) Text("Відкладено до ${formatDate(deferred)}", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (waiting) TextButton(onClick = resume) { Text("Повернути зараз") }
            else TextButton(
                onClick = defer,
                enabled = !changed && !item.immediate && item.status != Status.DONE,
            ) { Text("Відкласти") }
            TextButton(onClick = delete) {
                Text("Видалити виклик", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
