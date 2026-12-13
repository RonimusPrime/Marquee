package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

@Composable
fun SmartSearchDialog(kind: String, quality: String, watch: String, genre: String, genres: List<String>,
    onApply: (String, String, String, String) -> Unit, onClose: () -> Unit) {
    var k by remember { mutableStateOf(kind) }
    var q by remember { mutableStateOf(quality) }
    var w by remember { mutableStateOf(watch) }
    var g by remember { mutableStateOf(genre) }
    var choosing by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.background(Surface).padding(18.dp).widthIn(max = 550.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Smart search filters", color = Color.White, fontSize = 22.sp)
            SettingRow("Media type", k, Modifier.focusRequester(first)) { choosing = "Media type" }
            SettingRow("Resolution (any copy)", q) { choosing = "Resolution" }
            SettingRow("Viewing status", w) { choosing = "Viewing status" }
            SettingRow("Genre", g) { choosing = "Genre" }
            SettingRow("Apply filters", "Combine all selected conditions") { onApply(k, q, w, g) }
            SettingRow("Reset filters", "Return to normal search") { onApply("All", "Any", "All", "Any") }
            SettingRow("Cancel", "") { onClose() }
        }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); first.requestFocus() }
        choosing?.let { field ->
            val options = when(field) {
                "Media type" -> listOf("All", "Movies", "Shows")
                "Resolution" -> listOf("Any", "4K", "1080p", "720p", "SD", "Not checked")
                "Viewing status" -> listOf("All", "Unwatched", "Watched", "In progress")
                else -> listOf("Any") + genres
            }
            val selected = when(field) { "Media type" -> k; "Resolution" -> q; "Viewing status" -> w; else -> g }
            ChoiceDialog(field, options, selected, { it }) { choice ->
                if (choice != null) when(field) { "Media type" -> k = choice; "Resolution" -> q = choice; "Viewing status" -> w = choice; else -> g = choice }
                choosing = null
            }
        }
    }
}
