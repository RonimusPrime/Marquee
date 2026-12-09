package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.data.RemoteLink
import com.ronimus.marquee.model.Title
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Picks a Marquee on the network, pairing first if needed (the TV shows a code), then runs [onReady]
 * with the device and its token. Shown from "Play on TV" and Settings → TV remote.
 */
@Composable
fun TvPicker(vm: AppViewModel, title: String, onReady: suspend (RemoteLink.Device, String) -> Unit, onClose: () -> Unit) {
    val devices by remember { vm.remoteDevices() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pairing by remember { mutableStateOf<RemoteLink.Device?>(null) }
    var typing by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }

    fun use(d: RemoteLink.Device) = scope.launch {
        busy = true; error = null
        try {
            val token = vm.remoteToken(d)
            if (token == null) {
                vm.requestRemotePairing(d)
                pairing = d
            } else {
                onReady(d, token)
                onClose()
            }
        } catch (e: RemoteLink.RemoteException) {
            if (e.status == 401) { runCatching { vm.requestRemotePairing(d) }; pairing = d } else error = e.message
        } catch (e: Exception) {
            error = "Couldn't reach ${d.name}: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            busy = false
        }
    }

    if (typing) AlertDialog(
        onDismissRequest = { typing = false },
        title = { Text("TV's address") },
        text = {
            Column {
                Text("On the TV, open Marquee → Settings → TV and read the address shown there, for example 192.168.50.20:${RemoteLink.PORT}.", color = TextDim, fontSize = 13.sp)
                androidx.compose.material3.TextField(address, { address = it.trim().take(40) }, singleLine = true, placeholder = { Text("192.168.50.20:${RemoteLink.PORT}") },
                    modifier = Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val host = address.substringBefore(':')
                val port = address.substringAfter(':', "").toIntOrNull() ?: RemoteLink.PORT
                if (host.isNotBlank()) { typing = false; use(RemoteLink.Device("TV at $host", host, port)) }
            }) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancel") } },
    ) else if (pairing == null) AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (devices.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("  Looking for Marquee on your TV…", color = TextDim)
                    }
                    Text("Marquee must be open on the TV, on the same Wi-Fi as this device (not a guest network or VPN).", color = TextDim, fontSize = 13.sp)
                }
                devices.forEach { d ->
                    TextButton(onClick = { if (!busy) use(d) }, modifier = Modifier.fillMaxWidth()) {
                        Text("📺  ${d.name}", modifier = Modifier.fillMaxWidth(), fontSize = 16.sp)
                    }
                }
                TextButton(onClick = { typing = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Type the TV's address instead…", modifier = Modifier.fillMaxWidth(), fontSize = 14.sp, color = TextDim)
                }
                if (busy) Text("Connecting…", color = TextDim, fontSize = 13.sp)
                error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )

    pairing?.let { d ->
        PinPadDialog(
            title = "Code on ${d.name}",
            subtitle = "Type the 4 digits the TV is showing. You only do this once.",
            onPin = { code ->
                scope.launch {
                    try {
                        vm.pairRemote(d, code)
                        pairing = null
                        val token = vm.remoteToken(d) ?: return@launch
                        onReady(d, token)
                        onClose()
                    } catch (e: Exception) {
                        error = e.message
                        pairing = null
                    }
                }
                true
            },
            onCancel = { pairing = null },
        )
    }
}

/** Details on a phone/tablet: start this title on the TV and open the remote. */
@Composable
fun PlayOnTvButton(vm: AppViewModel, title: Title) {
    var picking by remember { mutableStateOf(false) }
    ActionButton("Play on TV", null, { picking = true })
    if (picking) TvPicker(vm, "Play on TV", onReady = { d, token -> vm.playOnTv(d, token, title) }) { picking = false }
}

/** The phone/tablet as a remote for what's playing on the TV. */
@Composable
fun RemoteScreen(vm: AppViewModel, device: RemoteLink.Device) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf<RemoteLink.NowPlaying?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(device) {
        token = runCatching { vm.remoteToken(device) }.getOrNull()
        while (true) {
            val t = token
            if (t != null) {
                runCatching { vm.remoteStatus(device, t) }
                    .onSuccess { now = it; error = null }
                    .onFailure { error = it.message ?: "Lost contact with ${device.name}" }
            }
            delay(1_000)
        }
    }
    fun send(action: String, ms: Long = 0, text: String = "") {
        val t = token ?: return
        scope.launch { runCatching { vm.remoteControl(device, t, action, ms, text) }.onFailure { error = it.message } }
    }
    var typed by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().background(Surface).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.back() }) { Text("← Back") }
            Spacer(Modifier.weight(1f))
            Text("Remote · ${device.name}", color = TextDim, fontSize = 14.sp)
        }
        // Typing on the tablet beats the TV's on-screen keyboard: the TV opens Search with this.
        Row(Modifier.fillMaxWidth(0.9f).padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(
                typed, { typed = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Search on ${device.name}") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { if (typed.isNotBlank()) send("search", text = typed) }),
            )
            TextButton(onClick = { if (typed.isNotBlank()) send("search", text = typed) }, enabled = typed.isNotBlank() && token != null) { Text("Search on TV") }
        }
        Spacer(Modifier.weight(1f))
        val n = now
        if (n == null || !n.active) {
            Text(if (n == null) "Connecting…" else "Nothing is playing on ${device.name}", color = TextDim, fontSize = 18.sp, textAlign = TextAlign.Center)
        } else {
            Text(n.label, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            val frac = if (n.durationMs > 0) (n.positionMs.toFloat() / n.durationMs).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth(0.8f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x44FFFFFF))) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Color(0xFFE50914)))
            }
            Text("${fmtTime(n.positionMs)} / ${fmtTime(n.durationMs)}", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                RemoteKey("−10s") { send("seekBy", -10_000) }
                RemoteKey(if (n.playing) "Pause" else "Play", big = true) { send("toggle") }
                RemoteKey("+30s") { send("seekBy", 30_000) }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                RemoteKey("−5 min") { send("seekBy", -300_000) }
                RemoteKey("Next") { send("next") }
                RemoteKey("+5 min") { send("seekBy", 300_000) }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = {
                    val t = token ?: return@TextButton
                    scope.launch { runCatching { vm.continueHere(device, t, n) }.onFailure { error = it.message } }
                }) { Text("Watch here instead") }
                TextButton(onClick = { send("stop") }) { Text("Stop on TV", color = Color(0xFFFF8A80)) }
            }
        }
        error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp), textAlign = TextAlign.Center) }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun RemoteKey(label: String, big: Boolean = false, onClick: () -> Unit) {
    val size = if (big) 96.dp else 72.dp
    Focusable(onClick = onClick, shape = CircleShape, focusScale = 1.05f) { focused ->
        Box(Modifier.size(size).clip(CircleShape).background(if (focused) Color.White else Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
            Text(label, color = if (focused) Color.Black else Color.White, fontSize = if (big) 18.sp else 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
