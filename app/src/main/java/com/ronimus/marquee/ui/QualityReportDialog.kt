package com.ronimus.marquee.ui

import kotlinx.coroutines.launch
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ronimus.marquee.data.QualityReport

/**
 * Resolution counts, films below 1080p, films with more than one copy (flagging the same cut at the
 * same quality twice) and episodes with two files. Resolutions not yet known can be measured here.
 */
@Composable
fun QualityReportDialog(vm: AppViewModel, onClose: () -> Unit) {
    val lib by vm.library.collectAsState()
    val revision by vm.qualityRevision.collectAsState()
    val check by vm.qualityCheck.collectAsState()
    val report = remember(lib, revision) { vm.qualityReport() }
    val first = remember { FocusRequester() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Quality & duplicates", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text(
                        "${report.films.size} films · ${formatSize(report.totalBytes)} · " +
                            report.counts.filterValues { it > 0 }.entries.joinToString(" · ") { "${it.key.label} ${it.value}" },
                        color = TextDim, fontSize = 14.sp,
                    )
                }
                when {
                    check != null -> TextButton(onClick = { vm.stopResolutionCheck() }) { Text("Stop") }
                    report.unchecked > 0 -> TextButton(onClick = { vm.checkResolutions() }, modifier = Modifier.focusRequester(first)) {
                        Text("Check resolutions (${report.unchecked})")
                    }
                }
                TextButton(onClick = { vm.saveQualityReport() }) { Text("Save to NAS") }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val printScope = androidx.compose.runtime.rememberCoroutineScope()
                if (Printing.available(ctx)) TextButton(onClick = { printScope.launch { Printing.printText(ctx, "Quality & duplicates", vm.qualityReportText()) } }) { Text("Print") }
                TextButton(onClick = onClose, modifier = if (report.unchecked == 0 && check == null) Modifier.focusRequester(first) else Modifier) { Text("Done") }
            }
            check?.let { (done, total) ->
                Column(Modifier.padding(top = 10.dp)) {
                    LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth())
                    Text("Reading resolutions from the NAS: $done of $total (headers only; you can close this and keep using Marquee)",
                        color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                section("Below 1080p", report.belowHd.size, "Every film here is 1080p or better.")
                items(report.belowHd, key = { "low:" + it.name + it.copies.first().path }) { f ->
                    Line(f.name, "${f.tier.label} · ${formatSize(f.size)}")
                }
                section("More than one copy", report.multiCopy.size, "No film has more than one copy.")
                items(report.multiCopy, key = { "multi:" + it.name + it.copies.first().path }) { f ->
                    Focusable(onClick = {}, focusScale = 1.0f, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) { focused ->
                    Column(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else Color(0xFF1E1E1E)).padding(10.dp)) {
                        Text(f.name + if (f.redundant) "  ·  same cut and quality twice" else "",
                            color = if (f.redundant) Color(0xFFFFB74D) else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        f.copies.forEach { c ->
                            Text("${listOfNotNull(c.edition, c.tier.label).joinToString(" · ")}  ·  ${formatSize(c.size)}  ·  ${c.path}",
                                color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    }
                }
                section("Episodes with more than one file", report.episodeDuplicates.size, "No episode has two files.")
                items(report.episodeDuplicates, key = { "ep:" + it.first }) { (name, paths) ->
                    Line(name, paths.joinToString("   ") { it.substringAfterLast('/') })
                }
                section("Largest films", report.largest.size, "")
                items(report.largest, key = { "big:" + it.name + it.copies.first().path }) { f ->
                    Line(f.name, "${formatSize(f.size)} · ${f.tier.label}")
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(title: String, count: Int, empty: String) {
    item(key = "h:$title") {
        Text("$title ($count)", color = Accent, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
    }
    if (count == 0 && empty.isNotEmpty()) item(key = "e:$title") { Text(empty, color = TextDim, fontSize = 13.sp) }
}

@Composable
private fun Line(name: String, detail: String) {
    // Focusable so a D-pad can scroll the list on TV.
    Focusable(onClick = {}, focusScale = 1.0f, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else Color(0xFF1E1E1E)).padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(name, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
