package com.ronimus.marquee.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.background
import com.ronimus.marquee.data.LibraryRepository
import kotlinx.coroutines.launch

@Composable
fun TrashDialog(vm: AppViewModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var listing by remember { mutableStateOf<LibraryRepository.TrashListing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<LibraryRepository.TrashEntry?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(reload) {
        busy = true
        try { listing = vm.listTrash() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { error = e.message }
        finally { busy = false }
    }
    Dialog(onDismissRequest = { if (!busy) onClose() }) {
        Column(Modifier.background(Surface).padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("NAS recycle bin", color = Color.White, fontSize = 24.sp)
            SettingRow(if (busy) "Working…" else "Done", "", Modifier.focusRequester(first)) { if (!busy) onClose() }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
            error?.let { Text(it, color = Color(0xFFFFAA80)) }
            val item = selected
            if (item != null) {
                Text("Restore ${item.title}? Existing files will not be overwritten.", color = Color.White)
                SettingRow("Confirm restore", "${item.remaining} files") {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try { val count = vm.restoreTrash(item); vm.showMessage("Restored $count files"); selected = null }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { error = e.message; selected = null }
                            finally { busy = false; reload++ }
                        }
                    }
                }
                SettingRow("Cancel", "") { if (!busy) selected = null }
            } else {
                LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listing?.entries.orEmpty(), key = { "${it.host}/${it.share}/${it.batch}" }) { entry ->
                        SettingRow(entry.title, "${entry.remaining} files · ${entry.host}/${entry.share}") { if (!busy) { error = null; selected = entry } }
                    }
                    if (listing?.entries?.isEmpty() == true) item { Text("No recoverable files found.", color = TextDim) }
                    items(listing?.errors.orEmpty()) { Text(it, color = TextDim, fontSize = 12.sp) }
                }
                SettingRow("Refresh", "") { if (!busy) { error = null; reload++ } }
            }
        }
    }
}
