package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title

/** Quick actions for a poster anywhere in the app: hold OK on the remote, or long-press on touch. */
@Composable
fun TitleMenu(vm: AppViewModel, title: Title) {
    val state by vm.userState.collectAsState()
    val settings by vm.settings.collectAsState()
    val kids = settings.currentProfile.kids
    val target = remember(title, state) { Rows.playTarget(title, state) }
    val watched = Rows.watched(title, state)
    val inContinue = remember(title, state) { Rows.continueWatching(listOf(title), state).isNotEmpty() }
    val first = remember { FocusRequester() }
    fun close() = vm.closeTitleMenu()

    Dialog(onDismissRequest = ::close) {
        Column(Modifier.ignoreHeldOk().width(420.dp).background(Color(0xFF1C1C1C), RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title.displayTitle + (title.displayYear?.let { " ($it)" } ?: ""), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
            val playLabel = when {
                title is Show && target.episode != null -> (if (target.startMs > 0) "Resume " else "Play ") + target.episode.code
                target.startMs > 0 -> "Resume"
                else -> "Play"
            }
            SettingRow(playLabel, "", Modifier.focusRequester(first)) { close(); vm.play(title) }
            if (title is Movie && title.versions.isNotEmpty()) SettingRow("Select Version", "Choose the exact video file") { close(); vm.selectVersion(title) }
            if (target.startMs > 0) SettingRow("Play from the beginning", "") { close(); vm.play(title, episode = target.episode, fromStart = true) }
            SettingRow("Details", "") { close(); vm.navigate(Screen.Details(title.id)) }
            SettingRow(if (watched) "Mark unwatched" else "Mark watched", if (title is Show) "Every episode" else "") { close(); vm.setWatched(title, !watched) }
            SettingRow(if (state.isFavorite(title.id)) "Remove from My List" else "Add to My List", "") { close(); vm.toggleFavorite(title.id) }
            if (!inContinue && target.startMs > 0 && state.dismissed[title.id]?.on == true) SettingRow("Restore to Continue Watching", "Keep the saved position") { close(); vm.restoreToContinue(title.id) }
            if (inContinue) SettingRow("Remove from Continue Watching", "Open details to confirm removal") { close(); vm.navigate(Screen.Details(title.id)) }
            if (!kids) SettingRow("Fix Info / artwork…", "Wrong film, wrong poster or backdrop") { close(); vm.openDetailsFor(title.id, "fix") }
            if (!kids) SettingRow("Add to collection…", "Your own collections, or a film series you have") { close(); vm.openDetailsFor(title.id, "collect") }
            if (!kids) SettingRow("Hide", "From rows and search; Settings → Library brings hidden titles back") { close(); vm.setHidden(title.id, true) }
            if (!kids && title is Movie) SettingRow("Delete…", "Removes the film from the NAS: its folder, versions, artwork and leftovers. Asks twice.") { close(); vm.askDelete(title) }
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(50); runCatching { first.requestFocus() } }
}
