package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.VideoFile

/**
 * Starts downloads, first asking (once, Android 13+) to show the progress notification. Downloads
 * work either way; without it they just have no visible notification.
 */
@Composable
fun rememberDownloader(vm: AppViewModel): (Title, List<VideoFile>) -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    return { title, files ->
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        files.forEach { vm.download(title, it) }
    }
}

/** What a file's offline state reads as, for a button. */
@Composable
private fun downloadLabel(vm: AppViewModel, file: VideoFile): Pair<String, Boolean> {
    val items by vm.offlineItems.collectAsState()
    val status by vm.offlineStatus.collectAsState()
    val item = items[file.key]
    val st = status[file.key]
    return when {
        item == null -> "Download" to false
        item.done -> "Downloaded ✓" to true
        st?.error != null -> "Download failed: retry" to false
        else -> "Downloading ${((st?.fraction ?: 0f) * 100).toInt()}%" to true
    }
}

/** Details button: download, show progress, explain a failure, or offer to remove the copy. */
@Composable
fun DownloadButton(vm: AppViewModel, title: Title, file: VideoFile) {
    val (label, present) = downloadLabel(vm, file)
    val status by vm.offlineStatus.collectAsState()
    val error = status[file.key]?.error
    var confirmRemove by remember { mutableStateOf(false) }
    var showError by remember { mutableStateOf(false) }
    val download = rememberDownloader(vm)
    ActionButton(
        if (error != null) "Download failed" else label, null,
        {
            when {
                error != null -> showError = true
                present -> confirmRemove = true
                else -> download(title, listOf(file))
            }
        },
    )
    if (confirmRemove) RemoveDialog(label.startsWith("Downloading"), formatSize(file.size), onRemove = { vm.removeDownload(file.key) }) { confirmRemove = false }
    if (showError && error != null) FailedDialog(error, formatSize(file.size),
        onRetry = { download(title, listOf(file)) }, onRemove = { vm.removeDownload(file.key) }) { showError = false }
}

@Composable
private fun FailedDialog(error: String, size: String, onRetry: () -> Unit, onRemove: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Download failed") },
        text = {
            Text(error + "\n\nThis copy is $size." +
                if (error.startsWith("Not enough space")) " Free up space, or download a smaller version (pick it with Play → version) if the film has one." else "")
        },
        confirmButton = { TextButton(onClick = { onClose(); onRetry() }) { Text("Retry") } },
        dismissButton = { TextButton(onClick = { onClose(); onRemove() }) { Text("Remove") } },
    )
}

/** Small per-episode version. */
@Composable
fun EpisodeDownloadButton(vm: AppViewModel, title: Title, file: VideoFile) {
    val (label, present) = downloadLabel(vm, file)
    var confirmRemove by remember { mutableStateOf(false) }
    val short = when {
        label.startsWith("Downloaded") -> "✓ Offline"
        label.startsWith("Downloading") -> label.removePrefix("Downloading ")
        label.startsWith("Download failed") -> "Retry"
        else -> "Download"
    }
    val download = rememberDownloader(vm)
    TextButton(onClick = { if (present) confirmRemove = true else download(title, listOf(file)) }) { Text(short, fontSize = 12.sp) }
    if (confirmRemove) RemoveDialog(label.startsWith("Downloading"), formatSize(file.size), onRemove = { vm.removeDownload(file.key) }) { confirmRemove = false }
}

@Composable
private fun RemoveDialog(inProgress: Boolean, size: String, onRemove: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (inProgress) "Cancel the download?" else "Remove the download?") },
        text = { Text(if (inProgress) "What's been copied so far is deleted." else "Frees $size on this device. The file on the NAS isn't touched.") },
        confirmButton = { TextButton(onClick = { onRemove(); onClose() }) { Text(if (inProgress) "Cancel download" else "Remove") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Keep") } },
    )
}

/** Settings → Downloads: everything on this device, with space used and free. */
@Composable
fun DownloadsDialog(vm: AppViewModel, onClose: () -> Unit) {
    val items by vm.offlineItems.collectAsState()
    val status by vm.offlineStatus.collectAsState()
    var confirmAll by remember { mutableStateOf(false) }
    val list = items.values.sortedByDescending { it.addedMs }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Downloads", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text("${list.size} · ${formatSize(vm.offlineUsedBytes)} used · ${formatSize(vm.offlineFreeBytes)} free on this device", color = TextDim, fontSize = 13.sp)
                }
                if (list.isNotEmpty()) TextButton(onClick = { confirmAll = true }) { Text("Remove all") }
                TextButton(onClick = onClose) { Text("Done") }
            }
            if (list.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Nothing downloaded. Use Download on a film or episode to watch it away from home.", color = TextDim)
                }
            } else LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { it.key }) { item ->
                    val st = status[item.key]
                    Row(
                        Modifier.fillMaxWidth().background(Color(0xFF222222), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.label, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            when {
                                item.done -> Text("On this device · ${formatSize(item.size)}", color = TextDim, fontSize = 12.sp)
                                st?.error != null -> Text("Stopped: ${st.error}", color = Color(0xFFFF8A80), fontSize = 12.sp, maxLines = 2)
                                else -> {
                                    Text("Downloading · ${((st?.fraction ?: 0f) * 100).toInt()}% of ${formatSize(item.size)}", color = TextDim, fontSize = 12.sp)
                                    LinearProgressIndicator(progress = { st?.fraction ?: 0f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                                }
                            }
                        }
                        TextButton(onClick = { vm.removeDownload(item.key) }) { Text(if (item.done) "Remove" else "Cancel") }
                    }
                }
            }
        }
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Remove all downloads?") },
        text = { Text("Frees ${formatSize(vm.offlineUsedBytes)} on this device. Nothing on the NAS is touched.") },
        confirmButton = { TextButton(onClick = { confirmAll = false; vm.removeAllDownloads() }) { Text("Remove all") } },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Keep") } },
    )
}

/** Phones/tablets, on a show's page: download the whole season, or the next few episodes not yet watched. */
@Composable
fun SeasonDownloadButtons(vm: AppViewModel, show: com.ronimus.marquee.model.Show, season: Int, watched: (VideoFile) -> Boolean) {
    val items by vm.offlineItems.collectAsState()
    val download = rememberDownloader(vm)
    val inSeason = show.episodes.filter { it.season == season }.map { it.file }
    val missing = inSeason.filter { it.key !in items }
    val nextUnwatched = show.episodes.sortedWith(compareBy({ it.season }, { it.episode }))
        .map { it.file }.filter { !watched(it) }.take(3)
    val nextMissing = nextUnwatched.filter { it.key !in items }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
        if (missing.isNotEmpty()) TextButton(onClick = { download(show, missing) }) {
            Text("Download season $season (${missing.size} · ${formatSize(missing.sumOf { it.size })})", fontSize = 13.sp)
        } else if (inSeason.isNotEmpty()) Text("Season $season is downloaded", color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        if (nextMissing.isNotEmpty()) TextButton(onClick = { download(show, nextMissing) }) {
            Text("Download next ${nextMissing.size} unwatched", fontSize = 13.sp)
        }
    }
}
