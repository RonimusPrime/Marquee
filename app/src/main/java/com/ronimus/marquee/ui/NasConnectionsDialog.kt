package com.ronimus.marquee.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.data.NasConnection
import com.ronimus.marquee.data.NasConnections
import com.ronimus.marquee.smb.DiscoveredNas
import com.ronimus.marquee.smb.NasDiscovery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class NasMode { LIST, DETAILS, ADD, EDIT, REPLACE, REMOVE }

@Composable
fun NasConnectionsDialog(vm: AppViewModel, onClose: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(NasMode.LIST) }
    var selected by remember { mutableStateOf<NasConnection?>(null) }
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    val connections = remember(settings, revision) { vm.nasConnections() }
    val editing = mode in setOf(NasMode.ADD, NasMode.EDIT, NasMode.REPLACE)
    val linked = selected?.let { NasConnections.folders(settings, it.host) }.orEmpty()
    val draft = NasConnection(host.trim(), user.trim(), domain.trim())
    val affected = NasConnections.affected(settings, selected, draft)
    val saved = vm.hasPassword(draft.host, draft.username) && draft.username.isNotBlank()
    val valid = NasConnections.validHost(draft.host) && '|' !in draft.username && (mode != NasMode.REPLACE || NasConnections.key(draft.host) != NasConnections.key(selected?.host.orEmpty()))

    fun clearStatus() { status = ""; failed = false }
    fun back() {
        password = ""; discovering = false; clearStatus()
        mode = if (editing && selected != null || mode == NasMode.REMOVE) NasMode.DETAILS else NasMode.LIST
    }
    fun edit(next: NasMode) {
        host = if (next == NasMode.REPLACE || next == NasMode.ADD) "" else selected?.host.orEmpty()
        user = selected?.username.orEmpty()
        domain = selected?.domain.orEmpty()
        password = ""; discovering = false; clearStatus()
        mode = next
    }
    fun runAction(action: suspend () -> String, done: () -> Unit = {}) {
        if (busy) return
        busy = true; status = "Connecting…"; failed = false
        scope.launch {
            try {
                val result = action()
                done()
                status = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                status = e.message ?: "Connection failed. Check the address, credentials and permissions."
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) { if (mode == NasMode.LIST) onClose() else back() } },
        title = { Text(when (mode) {
            NasMode.LIST -> "Manage NAS connections"
            NasMode.DETAILS -> selected?.host.orEmpty()
            NasMode.ADD -> "Add NAS connection"
            NasMode.EDIT -> "Edit NAS login"
            NasMode.REPLACE -> "Replace NAS address"
            NasMode.REMOVE -> "Remove saved connection?"
        }) },
        text = {
            Column(Modifier.widthIn(max = 520.dp).heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (mode) {
                    NasMode.LIST -> {
                        if (connections.isEmpty()) Text("No saved NAS connections.", color = TextDim)
                        connections.forEach { login ->
                            val count = NasConnections.folders(settings, login.host).size
                            SettingRow(login.host, "${login.username.ifBlank { "Guest" }} · $count media folders") {
                                selected = login; mode = NasMode.DETAILS; clearStatus()
                            }
                        }
                        ActionButton("Add NAS connection", null, { selected = null; edit(NasMode.ADD) }, primary = true)
                        Text("Use Replace NAS address after an upgrade or IP change. Media folders and viewing history stay intact.", color = TextDim, fontSize = 13.sp)
                    }
                    NasMode.DETAILS -> {
                        Text("${selected?.username.orEmpty().ifBlank { "Guest" }} · ${linked.size} linked media folders", color = TextDim)
                        linked.forEach { Text(it.label, fontSize = 13.sp) }
                        selected?.let { login ->
                            if (!busy) {
                                ActionButton("Test connection", null, { runAction({ vm.manageNas(login, login, "", false) }) }, primary = true)
                                ActionButton("Reconnect", null, { runAction({ vm.reconnectNas(login) }) })
                                ActionButton("Edit login", null, { edit(NasMode.EDIT) })
                                ActionButton("Replace NAS address", null, { edit(NasMode.REPLACE) })
                                if (linked.isEmpty()) ActionButton("Remove saved connection", null, { mode = NasMode.REMOVE; clearStatus() })
                            }
                            if (linked.isNotEmpty()) Text("To remove this address, first replace it or remove its media-folder references. No media files will be deleted.", color = TextDim, fontSize = 12.sp)
                        }
                    }
                    NasMode.ADD, NasMode.EDIT, NasMode.REPLACE -> {
                        if (mode == NasMode.REPLACE) Text("Move ${linked.size} media folders from ${selected?.host} to a new address. Share and folder names must match.", fontSize = 13.sp)
                        OutlinedTextField(host, { host = it.trim(); password = ""; clearStatus() },
                            label = { Text("NAS IP address or hostname") }, enabled = !busy && mode != NasMode.EDIT,
                            modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        if (mode != NasMode.EDIT && !busy) {
                            if (!discovering) ActionButton("Find NAS on my network", null, { discovering = true })
                            else {
                                val found by remember { NasDiscovery(context).discover() }.collectAsState(initial = emptyList<DiscoveredNas>())
                                if (found.isEmpty()) Text("Searching for NAS units…", color = TextDim, fontSize = 13.sp)
                                found.forEach { nas -> ActionButton("${nas.name} — ${nas.host}", null, {
                                    host = nas.host; password = ""; discovering = false; clearStatus()
                                }) }
                            }
                        }
                        OutlinedTextField(user, { user = it.trim(); password = ""; clearStatus() }, enabled = !busy,
                            label = { Text("Username (blank for guest)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(password, { password = it; clearStatus() }, enabled = !busy,
                            label = { Text(if (saved) "Password (saved — leave blank to keep)" else "Password") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        OutlinedTextField(domain, { domain = it.trim(); clearStatus() }, enabled = !busy,
                            label = { Text("Domain/workgroup (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        if (mode == NasMode.REPLACE) {
                            Text("Passwords are not copied from the old address. Enter the new NAS login. Test & save checks every affected folder before changing settings.",
                                color = TextDim, fontSize = 12.sp)
                            val targetCount = NasConnections.folders(settings, draft.host).size
                            if (targetCount > 0 && valid) Text("The destination already has $targetCount media folders. All ${affected.size} affected folders will use this login.", color = TextDim, fontSize = 13.sp)
                        }
                        if (!busy && valid) ActionButton("Test connection", null, { runAction({ vm.manageNas(selected, draft, password, false) }) })
                    }
                    NasMode.REMOVE -> {
                        Text("Forget ${selected?.host} and delete all saved SMB credentials for that address on this device? Media files, viewing history and other NAS connections are not deleted.")
                    }
                }
                if (status.isNotEmpty()) Text(status, color = if (failed) Color(0xFFFF8A80) else TextDim, fontSize = 13.sp)
            }
        },
        confirmButton = {
            when {
                editing -> TextButton(enabled = valid && !busy, onClick = {
                    runAction({ vm.manageNas(selected, draft, password, true) }, {
                        selected = draft; password = ""; discovering = false; revision++; mode = NasMode.DETAILS
                    })
                }) { Text("Test & save") }
                mode == NasMode.REMOVE -> TextButton(enabled = !busy && linked.isEmpty(), onClick = {
                    selected?.let { login ->
                        runAction({ vm.removeNas(login); "Saved connection removed." }, {
                            revision++; selected = null; mode = NasMode.LIST
                        })
                    }
                }) { Text("Remove") }
                else -> TextButton(enabled = !busy, onClick = { if (mode == NasMode.LIST) onClose() else back() }) { Text(if (mode == NasMode.LIST) "Close" else "Back") }
            }
        },
        dismissButton = if (editing || mode == NasMode.REMOVE) ({ TextButton(enabled = !busy, onClick = { back() }) { Text("Cancel") } }) else null,
    )
}
