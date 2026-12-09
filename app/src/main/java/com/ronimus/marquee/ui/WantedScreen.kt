package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ronimus.marquee.data.WantedList
import com.ronimus.marquee.model.Wanted

/** Settings → Wanted list: what to get, what's coming, and what arrived lately. */
@Composable
fun WantedScreen(vm: AppViewModel) {
    val state by vm.userState.collectAsState()
    val library by vm.library.collectAsState()
    val isTv = LocalIsTv.current
    val today = remember { java.time.LocalDate.now().toString() }
    val items = remember(state) { WantedList.active(state, today) }
    val arrived = remember(state) { WantedList.recentlyArrived(state, System.currentTimeMillis()) }
    val first = remember { FocusRequester() }

    LazyColumn(
        Modifier.fillMaxSize().background(Surface),
        contentPadding = if (isTv) PaddingValues(horizontal = TV_SAFE_H, vertical = TV_SAFE_V) else PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Column {
                TopNav(vm)
                Text("Wanted list", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text(
                    "${items.size} on the list. Add films from Search (\"Not in your library\") or Settings → Missing from collections. " +
                        "Each comes off by itself when it turns up on the NAS.",
                    color = TextDim, fontSize = 13.sp,
                )
                Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Save list to NAS", null, { vm.saveWantedList() }, modifier = Modifier.focusRequester(first))
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    if (Printing.available(ctx)) ActionButton("Print", null, { Printing.printText(ctx, "Wanted list", vm.wantedListText()) })
                    ActionButton("Search for a film", null, { vm.navigate(Screen.Search) })
                }
            }
        }
        if (items.isEmpty()) item { Text("Nothing on the list yet.", color = TextDim, modifier = Modifier.padding(top = 8.dp)) }
        items(items, key = { "w:" + WantedList.key(it.tmdbId, it.isShow) }) { w ->
            WantedRow(w, if (w.releaseDate.isNotEmpty() && w.releaseDate > today) "Coming ${w.releaseDate}" else "Out now", "Remove") { vm.toggleWanted(w) }
        }
        if (arrived.isNotEmpty()) {
            item { Text("Arrived in the last 30 days", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp)) }
            items(arrived, key = { "a:" + WantedList.key(it.tmdbId, it.isShow) }) { w ->
                val title = if (w.isShow) library.shows.firstOrNull { it.meta?.tmdbId == w.tmdbId } else library.movies.firstOrNull { it.meta?.tmdbId == w.tmdbId }
                WantedRow(w, "In your library", if (title != null) "Open" else null) { title?.let { vm.navigate(Screen.Details(it.id)) } }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun WantedRow(w: Wanted, status: String, action: String?, onAction: () -> Unit) {
    Focusable(onClick = onAction, focusScale = 1.0f, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else Color(0xFF1E1E1E)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(40.dp, 60.dp).background(Color(0xFF333333))) {
                if (w.poster != null) AsyncImage(w.poster, w.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f)) {
                Text(w.title + (w.year?.let { " ($it)" } ?: "") + if (w.isShow) "  · TV" else "", color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, color = if (status.startsWith("Coming")) Color(0xFF90CAF9) else TextDim, fontSize = 13.sp)
            }
            if (action != null) Text(action, color = if (focused) Color.White else TextDim, fontSize = 14.sp)
        }
    }
}
