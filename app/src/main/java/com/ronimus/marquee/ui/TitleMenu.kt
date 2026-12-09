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

    // The OK button that opened this menu is usually still held: its repeats and its release arrive
    // here. Ignore OK until a fresh press, or the held button would "click" the first option.
    var armed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = ::close) {
        Column(Modifier.onPreviewKeyEvent { e ->
            val k = e.nativeKeyEvent
            val ok = k.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k.keyCode == android.view.KeyEvent.KEYCODE_ENTER
            if (!ok || armed) false
            else if (k.action == android.view.KeyEvent.ACTION_DOWN && k.repeatCount == 0) { armed = true; false }
            else true
        }.width(420.dp).background(Color(0xFF1C1C1C), RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title.displayTitle + (title.displayYear?.let { " ($it)" } ?: ""), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
            val playLabel = when {
                title is Show && target.episode != null -> (if (target.startMs > 0) "Resume " else "Play ") + target.episode.code
                target.startMs > 0 -> "Resume"
                else -> "Play"
            }
            SettingRow(playLabel, "", Modifier.focusRequester(first)) { close(); vm.play(title) }
            SettingRow("Details", "") { close(); vm.navigate(Screen.Details(title.id)) }
            SettingRow(if (watched) "Mark unwatched" else "Mark watched", if (title is Show) "Every episode" else "") { close(); vm.setWatched(title, !watched) }
            SettingRow(if (state.isFavorite(title.id)) "Remove from My List" else "Add to My List", "") { close(); vm.toggleFavorite(title.id) }
            if (inContinue) SettingRow("Remove from Continue Watching", "Comes back when you play it again") { close(); vm.dismissFromContinue(title.id) }
            if (!kids) SettingRow("Hide", "From rows and search; Settings → Library brings hidden titles back") { close(); vm.setHidden(title.id, true) }
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(50); runCatching { first.requestFocus() } }
}
