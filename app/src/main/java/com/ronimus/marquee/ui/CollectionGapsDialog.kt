package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Settings → Missing from collections: every TMDB collection you own part of, with what's missing. */
@Composable
fun CollectionGapsDialog(vm: AppViewModel, onClose: () -> Unit) {
    val gaps by vm.gaps.collectAsState()
    val check by vm.gapCheck.collectAsState()
    val state by vm.userState.collectAsState()
    LaunchedEffect(Unit) { if (gaps.isEmpty()) vm.checkCollections() }
    val incomplete = gaps.filter { it.missing.isNotEmpty() || it.upcoming.isNotEmpty() }.sortedWith(compareBy({ it.missing.isEmpty() }, { it.name.lowercase() }))

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Missing from collections", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text(
                        "${gaps.size} collections checked · ${gaps.count { it.missing.isNotEmpty() }} incomplete · ${gaps.sumOf { it.missing.size }} films missing",
                        color = TextDim, fontSize = 14.sp,
                    )
                }
                if (check == null) TextButton(onClick = { vm.checkCollections() }) { Text("Check again") }
                TextButton(onClick = { vm.saveGapsReport() }, enabled = gaps.isNotEmpty()) { Text("Save to NAS") }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                if (Printing.available(ctx)) TextButton(onClick = { Printing.printText(ctx, "Missing from collections", vm.gapsReportText()) }, enabled = gaps.isNotEmpty()) { Text("Print") }
                TextButton(onClick = onClose) { Text("Done") }
            }
            check?.let { (done, total) ->
                LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                Text("Asking TMDB: $done of $total collections", color = TextDim, fontSize = 12.sp)
            }
            LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (incomplete.isEmpty() && check == null) item { Text("Every collection you own part of is complete.", color = TextDim) }
                items(incomplete, key = { it.collectionId }) { g ->
                    Column(Modifier.fillMaxWidth().background(Color(0xFF1E1E1E), RoundedCornerShape(6.dp)).padding(10.dp)) {
                        Text("${g.name}  ·  have ${g.owned} of ${g.owned + g.missing.size + g.upcoming.size}", color = Color.White, fontWeight = FontWeight.SemiBold)
                        // Each missing film can go on the Wanted list; it comes off by itself once it's on the NAS.
                        (g.missing.map { it to false } + g.upcoming.map { it to true }).forEach { (p, coming) ->
                            val wanted = com.ronimus.marquee.data.WantedList.has(state, p.tmdbId, false)
                            Focusable(onClick = { vm.toggleWanted(vm.wantedFrom(p)) }, focusScale = 1.0f, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { focused ->
                                Row(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else Color.Transparent).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        (if (coming) "Coming: " else "Missing: ") + p.title + " (" + (if (coming) p.releaseDate.ifEmpty { "TBA" } else (p.year?.toString() ?: "?")) + ")",
                                        color = if (coming) Color(0xFF90CAF9) else TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f),
                                    )
                                    Text(if (wanted) "✓ Wanted" else "+ Want", color = if (wanted) Color(0xFF81C784) else if (focused) Color.White else TextDim, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
