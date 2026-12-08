package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ronimus.marquee.data.CustomRow

/** Make or edit a rule-based Home row. Shows how many titles match as the rules change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomRowDialog(vm: AppViewModel, initial: CustomRow?, onClose: () -> Unit) {
    var row by remember { mutableStateOf(initial ?: CustomRow(id = "row-" + System.currentTimeMillis().toString(36), name = "")) }
    val genres = remember { vm.libraryGenres() }
    val decades = remember { vm.libraryDecades() }
    val count = remember(row) { vm.customRowCount(row) }
    var confirmDelete by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (initial == null) "New row" else "Edit row", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text(
                        "Matches $count title${if (count == 1) "" else "s"}" + if (count > 40) " · the row shows the first 40" else "",
                        color = if (count == 0) Color(0xFFFF8A80) else TextDim, fontSize = 14.sp,
                    )
                }
                if (initial != null) TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
                TextButton(onClick = onClose) { Text("Cancel") }
                TextButton(onClick = {
                    vm.saveCustomRow(row.copy(name = row.name.ifBlank { suggestName(row) }))
                    onClose()
                }) { Text("Save", fontWeight = FontWeight.Bold) }
            }
            LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Section2("Name") {
                        TextField(
                            row.name, { row = row.copy(name = it.take(40)) }, singleLine = true,
                            placeholder = { Text(suggestName(row)) }, modifier = Modifier.width(420.dp).focusRequester(nameFocus),
                        )
                    }
                }
                item {
                    Section2("Show") {
                        CustomRow.KINDS.forEach { (k, label) -> Pick(label, row.kind == k) { row = row.copy(kind = k) } }
                    }
                }
                if (genres.isNotEmpty()) item {
                    Section2("Genres (any of)") {
                        Pick("Any", row.genres.isEmpty()) { row = row.copy(genres = emptyList()) }
                        genres.forEach { g -> Pick(g, g in row.genres) { row = row.copy(genres = row.genres.toggle(g)) } }
                    }
                }
                if (decades.isNotEmpty()) item {
                    Section2("Released in") {
                        Pick("Any year", row.decades.isEmpty()) { row = row.copy(decades = emptyList()) }
                        decades.forEach { d -> Pick("${d}s", d in row.decades) { row = row.copy(decades = row.decades.toggle(d)) } }
                    }
                }
                item {
                    Section2("Rating") {
                        CustomRow.RATINGS.forEach { r -> Pick(if (r == 0.0) "Any" else "${r.toInt()}+ on TMDB", row.minRating == r) { row = row.copy(minRating = r) } }
                    }
                }
                if (vm.hasOmdbKey) {
                    item {
                        Section2("IMDb score") {
                            CustomRow.IMDB_MINS.forEach { r -> Pick(if (r == 0.0) "Any" else "$r+", row.minImdb == r) { row = row.copy(minImdb = r) } }
                        }
                    }
                    item {
                        Section2("Rotten Tomatoes") {
                            CustomRow.ROTTEN_MINS.forEach { r -> Pick(if (r == 0) "Any" else "$r%+", row.minRotten == r) { row = row.copy(minRotten = r) } }
                        }
                    }
                }
                item {
                    Section2("Film length") {
                        CustomRow.RUNTIMES.forEach { m -> Pick(if (m == 0) "Any" else "Up to $m min", row.maxRuntime == m) { row = row.copy(maxRuntime = m) } }
                    }
                }
                item {
                    Section2("Only") {
                        Pick("4K films", row.uhdOnly) { row = row.copy(uhdOnly = !row.uhdOnly) }
                        Pick("Not watched yet", row.unwatchedOnly) { row = row.copy(unwatchedOnly = !row.unwatchedOnly) }
                    }
                }
                item {
                    Section2("Order") {
                        CustomRow.SORTS.filter { (k, _) -> k !in CustomRow.SCORE_SORTS || vm.hasOmdbKey }.forEach { (k, label) -> Pick(label, row.sort == k) { row = row.copy(sort = k) } }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { if (initial == null) runCatching { nameFocus.requestFocus() } }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete \"${row.name}\"?") },
        text = { Text("The row goes from Home for every profile on this device. No titles are touched.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteCustomRow(row.id); onClose() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
    )
}

/** A name from the rules, used when the user leaves Name empty: "Sci-Fi from the 1980s". */
fun suggestName(r: CustomRow): String {
    val what = when {
        r.genres.size in 1..2 -> r.genres.joinToString(" & ")
        r.kind == "movies" -> "Films"
        r.kind == "shows" -> "Shows"
        else -> "My picks"
    }
    val parts = listOfNotNull(
        if (r.uhdOnly) "4K" else null,
        if (r.unwatchedOnly) "Unwatched" else null,
    )
    val prefix = if (parts.isEmpty()) "" else parts.joinToString(" ") + " "
    val decade = r.decades.sorted().let { d ->
        when {
            d.isEmpty() -> ""
            d.size == 1 -> " from the ${d[0]}s"
            else -> " from the ${d.first()}s–${d.last()}s"
        }
    }
    val short = if (r.maxRuntime > 0) " under ${r.maxRuntime} min" else ""
    return (prefix + what + decade + short).take(40)
}

private fun <T> List<T>.toggle(v: T): List<T> = if (v in this) this - v else this + v

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section2(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, color = Accent, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun Pick(text: String, selected: Boolean, onClick: () -> Unit) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(16.dp), focusScale = 1.05f) { focused ->
        Text(
            text,
            color = when { focused -> Color.Black; selected -> Color.Black; else -> Color.White },
            fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier
                .background(
                    when { focused -> Color.White; selected -> Color(0xFFDDDDDD); else -> Color(0x22FFFFFF) },
                    RoundedCornerShape(16.dp),
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
