package app.john.clinical.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable

@Composable
internal fun OrderButtons(title: String, index: Int, size: Int, move: (Int) -> Unit) {
    IconButton(onClick = { move(-1) }, enabled = index > 0) { Icon(Icons.Default.KeyboardArrowUp, "Вище · ${title}") }
    IconButton(onClick = { move(1) }, enabled = index + 1 < size) { Icon(Icons.Default.KeyboardArrowDown, "Нижче · ${title}") }
}
