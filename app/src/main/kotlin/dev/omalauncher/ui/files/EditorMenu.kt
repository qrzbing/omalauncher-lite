package dev.omalauncher.ui.files

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.MenuItems
import dev.omalauncher.ui.holdsKeys

@Composable
internal fun MenuPopup(
    items: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    /** TopEnd drops down from a header; BottomEnd grows up from a bar at the bottom. */
    alignment: Alignment = Alignment.TopEnd,
) {
    Popup(alignment = alignment, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        LauncherDirection { Box(Modifier.holdsKeys()) { MenuItems(items, onDismiss, minWidth = 200.dp, itemPadding = 13.dp) } }
    }
}
