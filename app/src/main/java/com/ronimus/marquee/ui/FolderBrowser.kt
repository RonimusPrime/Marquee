package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.smb.SmbBrowser
import com.ronimus.marquee.smb.SmbCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Browse the NAS: shares first, then folders. "Use this folder" returns (share, path).
 * Starts inside [startShare]/[startPath] when editing an existing source.
 */
@Composable
fun FolderBrowserDialog(
    host: String,
    credentials: SmbCredentials,
    startShare: String,
    startPath: String,
    onPick: (share: String, path: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var retry by remember { mutableStateOf(0) }
    val browser = remember(host, credentials, retry) { SmbBrowser(host, credentials) }
    DisposableEffect(browser) { onDispose { Thread { browser.close() }.start() } }

    var share by remember { mutableStateOf(startShare) }
    var path by remember { mutableStateOf(startPath.trim('/')) }
    var entries by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }

    LaunchedEffect(share, path, retry) {
        entries = null
        error = null
        try {
            entries = withContext(Dispatchers.IO) {
                if (share.isEmpty()) browser.listShares() else browser.listFolders(share, path)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (share.isEmpty()) {
                "Couldn't list the shares on $host (${e.message}). Some NAS units hide them from guests: enter a username, or type the share name instead."
            } else {
                e.message ?: "Couldn't open this folder"
            }
        }
    }

    val location = when {
        share.isEmpty() -> "\\\\$host"
        path.isEmpty() -> "\\\\$host\\$share"
        else -> "\\\\$host\\$share\\" + path.replace('/', '\\')
    }

    fun goUp() {
        entries = null; error = null
        when {
            path.isNotEmpty() -> path = path.substringBeforeLast('/', "")
            share.isNotEmpty() -> share = ""
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose the media folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(location, color = TextDim, fontSize = 13.sp)
                if (share.isNotEmpty() && entries != null && error == null) {
                    ActionButton("Use this folder", null, { onPick(share, path) }, primary = true, modifier = Modifier.padding(vertical = 4.dp))
                }
                val list = entries
                when {
                    error != null -> {
                        Text(error!!, color = Color(0xFFFF8A80), fontSize = 13.sp)
                        ActionButton("Retry", null, { entries = null; error = null; retry++ })
                    }
                    list == null -> CircularProgressIndicator(color = Accent, modifier = Modifier.padding(16.dp))
                    else -> LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (share.isNotEmpty()) {
                            item { BrowserRow("⬑  Up one level", Modifier) { goUp() } }
                        }
                        if (list.isEmpty()) {
                            item { Text(if (share.isEmpty()) "No shares found" else "No sub-folders", color = TextDim, modifier = Modifier.padding(8.dp)) }
                        }
                        items(list, key = { it }) { name ->
                            val mod = if (name == list.first()) Modifier.focusRequester(first) else Modifier
                            BrowserRow((if (share.isEmpty()) "🖧  " else "📁  ") + name, mod) {
                                entries = null; error = null
                                if (share.isEmpty()) share = name else path = if (path.isEmpty()) name else "$path/$name"
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        dismissButton = if (share.isNotEmpty()) ({ TextButton(onClick = { goUp() }) { Text("Up") } }) else null,
    )
    LaunchedEffect(entries) { if (!entries.isNullOrEmpty()) runCatching { first.requestFocus() } }
}

@Composable
private fun BrowserRow(label: String, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, focusScale = 1.02f, shape = RoundedCornerShape(6.dp), modifier = modifier.fillMaxWidth()) { focused ->
        Text(
            label,
            color = if (focused) Color.Black else Color.White,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth().background(if (focused) Color.White else SurfaceRaised).padding(12.dp),
        )
    }
}
