package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ronimus.marquee.data.Profile

@Composable
fun ProfileAvatar(p: Profile, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size / 5)).background(Color(p.color)), contentAlignment = Alignment.Center) {
        Text(p.name.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.Black, fontSize = (size.value * 0.45f).sp)
        if (p.kids) Text(
            "KIDS", color = Color.White, fontSize = (size.value * 0.13f).coerceAtLeast(8f).sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = size / 14),
        )
    }
}

/** "Who's watching?": shown at start (when there's more than one profile) and from the profile button. */
@Composable
fun ProfilePickerDialog(vm: AppViewModel) {
    val settings by vm.settings.collectAsState()
    val profiles = settings.allProfiles
    var askingPinFor by remember { mutableStateOf<Profile?>(null) }
    val first = remember { FocusRequester() }
    val isTv = LocalIsTv.current

    Dialog(onDismissRequest = { vm.closeProfilePicker() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF0B0B0B)).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Who's watching?", color = Color.White, fontSize = if (isTv) 40.sp else 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(36.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(if (isTv) 32.dp else 16.dp)) {
                profiles.forEach { p ->
                    val current = p.id == settings.activeProfile
                    Focusable(
                        onClick = { if (vm.switchNeedsPin(p)) askingPinFor = p else vm.switchProfile(p) },
                        shape = RoundedCornerShape(12.dp), focusScale = 1.1f,
                        modifier = if (current) Modifier.focusRequester(first) else Modifier,
                    ) { focused ->
                        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            ProfileAvatar(p, if (isTv) 120.dp else 84.dp)
                            Text(
                                p.name, color = if (focused || current) Color.White else TextDim, fontSize = 18.sp,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("Add or change profiles in Settings → Profiles", color = TextDim, fontSize = 13.sp)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    askingPinFor?.let { target ->
        PinPadDialog(
            title = "Enter PIN",
            subtitle = "to switch to ${target.name}",
            onPin = { pin -> vm.checkPin(pin).also { ok -> if (ok) { askingPinFor = null; vm.switchProfile(target) } } },
            onCancel = { askingPinFor = null },
        )
    }
}

/**
 * Four-digit PIN pad that works with a D-pad. [onPin] returns false for a wrong PIN, which clears the
 * dots and says so; true closes the pad (the caller decides what happens next).
 */
@Composable
fun PinPadDialog(title: String, subtitle: String?, onPin: (String) -> Boolean, onCancel: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    fun press(k: String) {
        error = null
        when (k) {
            "⌫" -> entered = entered.dropLast(1)
            "Clear" -> entered = ""
            else -> if (entered.length < 4) {
                entered += k
                if (entered.length == 4) {
                    val pin = entered
                    if (!onPin(pin)) { error = "Wrong PIN"; entered = "" }
                }
            }
        }
    }
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF1A1A1A)).padding(24.dp).width(320.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            subtitle?.let { Text(it, color = TextDim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)) }
            Row(Modifier.padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { i ->
                    Box(Modifier.size(18.dp).clip(CircleShape).background(if (i < entered.length) Color.White else Color(0x33FFFFFF)))
                }
            }
            Text(error ?: " ", color = Color(0xFFFF8A80), fontSize = 13.sp)
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("Clear", "0", "⌫")).forEach { row ->
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { k ->
                        Focusable(
                            onClick = { press(k) }, shape = RoundedCornerShape(10.dp), focusScale = 1.08f,
                            modifier = if (k == "1") Modifier.focusRequester(first) else Modifier,
                        ) { focused ->
                            Box(
                                Modifier.size(width = 80.dp, height = 56.dp).background(if (focused) Color.White else Color(0x22FFFFFF)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(k, color = if (focused) Color.Black else Color.White, fontSize = if (k.length > 1) 15.sp else 22.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            TextButton(onClick = onCancel, modifier = Modifier.padding(top = 12.dp)) { Text("Cancel") }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** Settings in a kids profile with a PIN: asks for it first. */
@Composable
fun SettingsPinGate(vm: AppViewModel) {
    Box(Modifier.fillMaxSize().background(Surface))
    PinPadDialog(
        title = "Settings are locked",
        subtitle = "Enter the parental PIN",
        onPin = { vm.unlockSettings(it) },
        onCancel = { vm.back() },
    )
}

/** Choose a new PIN: enter it, then again to confirm. */
@Composable
fun PinSetupDialog(onDone: (String?) -> Unit) {
    var firstPin by remember { mutableStateOf<String?>(null) }
    if (firstPin == null) {
        PinPadDialog("New PIN", "Choose 4 digits", onPin = { firstPin = it; true }, onCancel = { onDone(null) })
    } else {
        // Keyed on the first PIN so the pad starts empty for the second entry.
        androidx.compose.runtime.key(firstPin) {
            PinPadDialog("Confirm PIN", "Enter the same 4 digits again", onPin = { pin ->
                if (pin == firstPin) { onDone(pin); true } else false
            }, onCancel = { onDone(null) })
        }
    }
}

/** Switch, rename, kids on/off and rating, delete. */
@Composable
fun ProfileEditDialog(vm: AppViewModel, profile: Profile, onClose: () -> Unit) {
    val settings by vm.settings.collectAsState()
    // Gone (just removed): the caller closes the dialog.
    val p = settings.allProfiles.firstOrNull { it.id == profile.id } ?: return
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val isMain = p.id == Profile.MAIN
    val active = p.id == settings.activeProfile

    AlertDialog(
        onDismissRequest = onClose,
        title = { Row(verticalAlignment = Alignment.CenterVertically) { ProfileAvatar(p, 40.dp); Text("  ${p.name}") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!active) DialogAction("Switch to ${p.name}", Modifier.focusRequester(first)) {
                    onClose(); if (vm.switchNeedsPin(p)) vm.openProfilePicker() else vm.switchProfile(p)
                }
                DialogAction("Rename", if (active) Modifier.focusRequester(first) else Modifier) { renaming = true }
                if (!isMain) {
                    DialogAction(if (p.kids) "Kids profile: On" else "Kids profile: Off") { vm.updateProfile(p.copy(kids = !p.kids)) }
                    if (p.kids) DialogAction("Highest rating: ${p.kidsLevel}") {
                        val next = when (p.kidsLevel) { "G" -> "PG"; "PG" -> "PG-13"; else -> "G" }
                        vm.updateProfile(p.copy(kidsLevel = next))
                    }
                    DialogAction("Colour") {
                        val i = Profile.COLORS.indexOf(p.color)
                        vm.updateProfile(p.copy(color = Profile.COLORS[(i + 1) % Profile.COLORS.size]))
                    }
                    if (!active) DialogAction("Remove from this device") { confirmDelete = true }
                }
                if (p.kids) Text(
                    "Kids see films and shows rated ${p.kidsLevel} or lower (US ratings), plus unrated animation and family titles." +
                        if (settings.pinHash.isBlank()) " Set a parental PIN so they can't leave their profile or open Settings." else "",
                    color = TextDim, fontSize = 12.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    if (renaming) NameDialog("Rename profile", p.name) { name ->
        renaming = false
        if (name != null && name.isNotBlank()) vm.updateProfile(p.copy(name = name.trim().take(24)))
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Remove ${p.name}?") },
        text = { Text("Its progress and My List stay on the NAS: adding a profile with the same name brings them back.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteProfile(p); onClose() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

/** New profile: a name, then whether it's for kids. */
@Composable
fun AddProfileDialog(vm: AppViewModel, onClose: (Profile?) -> Unit) {
    var name by remember { mutableStateOf<String?>(null) }
    if (name == null) {
        NameDialog("New profile", "") { n -> if (n.isNullOrBlank()) onClose(null) else name = n }
    } else {
        val first = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { onClose(null) },
            title = { Text("Is ${name!!.trim()} a kids profile?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DialogAction("No, a regular profile", Modifier.focusRequester(first)) { onClose(vm.addProfile(name!!, kids = false)) }
                    DialogAction("Yes: only titles rated PG or lower") { onClose(vm.addProfile(name!!, kids = true)) }
                }
            },
            confirmButton = { TextButton(onClick = { onClose(null) }) { Text("Cancel") } },
        )
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String?) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = { TextField(value, { value = it.take(24) }, singleLine = true, placeholder = { Text("Name") }) },
        confirmButton = { TextButton(onClick = { onDone(value) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}

@Composable
private fun DialogAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, focusScale = 1.02f, shape = RoundedCornerShape(6.dp), modifier = modifier.fillMaxWidth()) { focused ->
        Text(
            text, color = if (focused) Color.Black else Color.White,
            modifier = Modifier.fillMaxWidth().background(if (focused) Color.White else Color(0x14FFFFFF)).padding(12.dp),
        )
    }
}
