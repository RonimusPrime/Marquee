package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ronimus.marquee.data.LibraryIntelligence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LibraryIntelligenceDialog(
    vm: AppViewModel,
    onClose: () -> Unit,
    onQuality: () -> Unit,
    onCollections: () -> Unit,
    onMatches: () -> Unit,
) {
    val lib by vm.library.collectAsState()
    val revision by vm.qualityRevision.collectAsState()
    val report by produceState<LibraryIntelligence.Report?>(null, lib, revision) {
        value = withContext(Dispatchers.Default) { LibraryIntelligence.build(lib, vm::knownHeight) }
    }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Library Intelligence Center", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("Indexed media · read-only overview", color = TextDim, fontSize = 13.sp)
                }
                ActionButton("Done", null, onClose, modifier = Modifier.focusRequester(first))
            }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
            val r = report
            if (r == null) {
                Text("Analyzing library…", color = Color.White, modifier = Modifier.padding(top = 20.dp))
            } else {
                LazyColumn(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        Text("${r.movies} movies  ·  ${r.shows} shows  ·  ${r.episodes} episodes", color = Color.White, fontSize = 20.sp)
                        Text("${r.files} indexed video files  ·  ${formatSize(r.bytes)}", color = TextDim, fontSize = 16.sp)
                    }
                    item { SettingRow("Quality & editions", r.quality.entries.joinToString(" · ") { "${it.key.label}: ${it.value}" } + "\n${r.multiVersionMovies} multi-version movies · ${r.possibleRedundancy} possible redundant copies") { onQuality() } }
                    item { SettingRow("Metadata & matches", "${r.missingMetadata} without matched metadata") { onMatches() } }
                    item { SettingRow("Artwork health", "${r.missingPosters} missing posters · ${r.missingBackdrops} missing dedicated backdrops") { onClose(); vm.checkArtwork() } }
                    item { SettingRow("Audio & subtitles", "${r.noSidecarSubtitles} movie files without sidecar subtitles. Embedded tracks require a check.") { onClose(); vm.checkTracks() } }
                    item { SettingRow("Collection completeness", "Find missing movies in your collections") { onCollections() } }
                    item { SettingRow("Audit NAS folders", "Inspect files and folders; this is a separate full audit") { onClose(); vm.writeAudit() } }
                    item { SettingRow("Save overview to NAS", "Export this summary as a text report") { onClose(); vm.saveIntelligenceReport(r) } }
                    item { Text("Indexed storage by share", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp)) }
                    items(r.storage) { s ->
                        Text("${s.label}  ·  ${s.files} files  ·  ${formatSize(s.bytes)}", color = TextDim, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
