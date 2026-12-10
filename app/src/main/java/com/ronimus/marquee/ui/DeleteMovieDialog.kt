package com.ronimus.marquee.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.model.Movie
import kotlinx.coroutines.launch

/**
 * Delete a film from the NAS, as if it never existed: its own folder with everything in it, or (in a
 * shared folder) its files and their sidecars. Lists every file first, then asks a second time.
 */
@Composable
fun DeleteMovieDialog(vm: AppViewModel, movie: Movie, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var stage by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(movie.id) {
        runCatching { vm.filesToDelete(movie) }.onSuccess { files = it }.onFailure { error = it.message ?: "Couldn't list its files" }
    }
    val list = files
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (stage == 1) "Delete ${movie.displayTitle}?" else "Are you sure?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when {
                    list == null && error == null -> Text("Checking what belongs to it…", color = TextDim)
                    list != null && stage == 1 -> {
                        val folders = list.filter { it.endsWith("/") }
                        val plain = list.filterNot { it.endsWith("/") }
                        Text(
                            if (folders.isNotEmpty()) "Its folder and everything in it will be deleted from the NAS: ${plain.size} file(s) in ${folders.size} folder(s)."
                            else "These ${plain.size} file(s) will be deleted from the NAS (it shares its folder, so only its own files go):",
                            fontSize = 14.sp,
                        )
                        folders.sortedBy { it.length }.forEach { Text("📁 ${it.removeSuffix("/")}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)) }
                        plain.take(60).forEach { Text(it.substringAfterLast('/'), color = TextDim, fontSize = 12.sp) }
                        if (plain.size > 60) Text("…and ${plain.size - 60} more", color = TextDim, fontSize = 12.sp)
                        Text("If the share has a recycle bin, they go there; otherwise this can't be undone.", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    list != null -> Text("${movie.displayTitle} and all ${list.count { !it.endsWith("/") }} file(s) will be permanently removed from the NAS.")
                }
                error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            if (list != null) TextButton(enabled = !busy, onClick = {
                if (stage == 1) stage = 2
                else {
                    busy = true
                    scope.launch {
                        runCatching { vm.deleteMovie(movie, list) }
                            .onSuccess { onClose() }
                            .onFailure { error = it.message; busy = false }
                    }
                }
            }) { Text(if (busy) "Deleting…" else if (stage == 1) "Delete" else "Yes, delete everything", color = Color(0xFFFF6E6E)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") } },
    )
}
