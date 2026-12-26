package app.john.clinical.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction

@Composable
internal fun EntryField(
    value: String,
    change: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    done: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value, change, modifier, label = { Text(label) }, singleLine = singleLine, minLines = minLines, maxLines = maxLines,
        keyboardOptions = if (done == null) KeyboardOptions.Default else KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { done?.invoke() }),
    )
}
