package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.model.Title

/** "Surprise me": a random well-rated film or show you haven't seen, from what the tab is showing. */
@Composable
fun SurpriseDialog(vm: AppViewModel, pool: List<Title>, onClose: () -> Unit) {
    val state by vm.userState.collectAsState()
    val scoreMap by vm.scores.collectAsState()
    val random = remember { java.util.Random() }
    val shown = remember { mutableSetOf<String>() }
    fun next(): Title? = Rows.surprise(pool, state, vm.scoreLookup(scoreMap), shown, random)?.also { shown += it.id }
    var pick by remember { mutableStateOf(next()) }
    val playFocus = remember { FocusRequester() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Row(
            Modifier.width(720.dp).background(Color(0xFF1C1C1C), RoundedCornerShape(14.dp)).padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val t = pick
            if (t == null) {
                Column {
                    Text("Nothing left to suggest", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Everything here is watched or already started.", color = TextDim, modifier = Modifier.padding(vertical = 10.dp))
                    ActionButton("Close", null, onClose, modifier = Modifier.focusRequester(playFocus))
                }
            } else {
                Box(Modifier.size(170.dp, 255.dp).background(SurfaceRaised, RoundedCornerShape(8.dp))) {
                    t.posterUrl?.let { AsyncImage(it, t.displayTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                Column(Modifier.weight(1f)) {
                    Text("How about…", color = TextDim, fontSize = 13.sp)
                    Text(t.displayTitle, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val facts = listOfNotNull(
                        t.displayYear?.toString(),
                        t.meta?.runtimeMin?.takeIf { it > 0 }?.let { "${it / 60}h ${it % 60}m" },
                        t.meta?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) },
                        vm.scoreLookup(scoreMap)(t)?.imdb?.let { "IMDb $it" },
                        vm.scoreLookup(scoreMap)(t)?.rottenTomatoes?.let { "RT $it" },
                    )
                    Text(facts.joinToString("   "), color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                    t.meta?.genres?.takeIf { it.isNotEmpty() }?.let { Text(it.take(3).joinToString(" · "), color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                    t.meta?.overview?.let { Text(it, color = Color(0xFFDDDDDD), fontSize = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp)) }
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionButton("Play", null, { onClose(); vm.play(t) }, modifier = Modifier.focusRequester(playFocus))
                        ActionButton("Another", null, { pick = next() })
                        ActionButton("Details", null, { onClose(); vm.navigate(Screen.Details(t.id)) })
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(50); runCatching { playFocus.requestFocus() } }
}
