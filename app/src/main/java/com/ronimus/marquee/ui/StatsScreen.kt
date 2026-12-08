package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormatSymbols

/** Viewing stats for the current profile, plus library totals. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(vm: AppViewModel) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val settings by vm.settings.collectAsState()
    var period by remember { mutableIntStateOf(0) }
    val stats = remember(library, state, period) { vm.watchStats(period) }
    val totals = remember(library, state) { vm.libraryTotals() }
    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val first = remember { FocusRequester() }
    val isTv = LocalIsTv.current

    LazyColumn(
        Modifier.fillMaxSize().background(Surface),
        contentPadding = if (isTv) androidx.compose.foundation.layout.PaddingValues(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)
            else androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column {
                if (!isTv) TopNav(vm)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Your stats · ${settings.currentProfile.name}", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.navigate(Screen.History) }) { Text("Watch history") }
                }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("$year", "${year - 1}", "All time").forEachIndexed { i, label ->
                        Focusable(onClick = { period = i }, shape = RoundedCornerShape(16.dp), modifier = if (i == 0) Modifier.focusRequester(first) else Modifier) { f ->
                            Text(label, color = if (f || period == i) Color.Black else Color.White, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.background(if (f) Color.White else if (period == i) Color(0xFFDDDDDD) else Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("%.0f".format(stats.hours), "hours watched")
                Tile("${stats.films}", "films finished")
                Tile("${stats.episodes}", "episodes finished")
                stats.topShow?.let { Tile(it.first, "most-watched show · ${it.second} episodes") }
                stats.longestFilm?.let { Tile("${it.second / 60}h ${it.second % 60}m", "longest film: ${it.first}") }
                stats.busiestMonth?.let { Tile(DateFormatSymbols.getInstance().months[it.first - 1], "busiest month · ${it.second} finished") }
            }
        }
        if (stats.topGenres.isNotEmpty()) item { Ranked("Top genres", stats.topGenres.map { it.first to "%.0f h".format(it.second) }) }
        if (stats.topActors.isNotEmpty()) item { Ranked("Seen most", stats.topActors.map { it.first to "${it.second} films" }) }
        if (stats.topDecades.isNotEmpty()) item { Ranked("Favourite decades", stats.topDecades.map { "${it.first}s" to "${it.second} films" }) }
        if (stats.films == 0 && stats.episodes == 0) item { Text("Nothing finished in this period yet.", color = TextDim) }
        item {
            Column {
                Text("Your library", color = Accent, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile("${totals.films}", "films · ${percent(totals.filmsWatched, totals.films)} watched")
                    Tile("${totals.shows}", "shows · ${totals.episodes} episodes, ${percent(totals.episodesWatched, totals.episodes)} watched")
                    Tile(formatSize(totals.bytes), "on the NAS")
                }
            }
        }
        item {
            Text("Counted from your watch history (each viewing to the end). Plays from before the history existed count once, at their last play.",
                color = TextDim, fontSize = 12.sp)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

private fun percent(part: Int, whole: Int) = if (whole == 0) "0%" else "${(100.0 * part / whole).toInt()}%"

@Composable
private fun Tile(value: String, label: String) {
    Focusable(onClick = {}, shape = RoundedCornerShape(12.dp), focusScale = 1.03f) { f ->
        Column(Modifier.width(230.dp).background(if (f) Color(0xFF2C2C2C) else Color(0xFF1E1E1E), RoundedCornerShape(12.dp)).padding(16.dp)) {
            Text(value, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black, maxLines = 1)
            Text(label, color = TextDim, fontSize = 13.sp, maxLines = 2)
        }
    }
}

@Composable
private fun Ranked(title: String, rows: List<Pair<String, String>>) {
    Column {
        Text(title, color = Accent, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(bottom = 6.dp))
        rows.forEachIndexed { i, (name, value) ->
            Focusable(onClick = {}, shape = RoundedCornerShape(6.dp), focusScale = 1.0f, modifier = Modifier.fillMaxWidth()) { f ->
                Row(Modifier.fillMaxWidth().background(if (f) Color(0x33FFFFFF) else Color.Transparent).padding(vertical = 6.dp, horizontal = 8.dp)) {
                    Text("${i + 1}.  $name", color = Color.White, modifier = Modifier.weight(1f))
                    Text(value, color = TextDim)
                }
            }
        }
    }
}

/** Settings → New episodes out. */
@Composable
fun NewEpisodesDialog(vm: AppViewModel, onClose: () -> Unit) {
    val found by vm.newEpisodes.collectAsState()
    val check by vm.newEpisodesCheck.collectAsState()
    LaunchedEffect(Unit) { if (found == null) vm.checkNewEpisodes() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("New episodes out", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text("Aired in the last 4 months, not on the NAS yet (from TMDB)", color = TextDim, fontSize = 14.sp)
                }
                if (check == null) TextButton(onClick = { vm.checkNewEpisodes() }) { Text("Check again") }
                TextButton(onClick = onClose) { Text("Done") }
            }
            check?.let { (done, total) ->
                LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                Text("Checking $done of $total shows", color = TextDim, fontSize = 12.sp)
            }
            LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val list = found.orEmpty()
                if (list.isEmpty() && check == null && found != null) item { Text("You're up to date: no new episodes are missing.", color = TextDim) }
                items(list, key = { it.show.id }) { n ->
                    Focusable(onClick = { onClose(); vm.navigate(Screen.Details(n.show.id)) }, focusScale = 1.0f, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) { f ->
                        Column(Modifier.fillMaxWidth().background(if (f) Color(0x33FFFFFF) else Color(0xFF1E1E1E)).padding(10.dp)) {
                            Text("${n.show.displayTitle} · ${n.episodes.size} new", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(n.episodes.joinToString("  ·  ") { e -> "S%02dE%02d".format(e.season, e.episode) + (e.name?.let { " $it" } ?: "") + " (${e.airDate})" },
                                color = TextDim, fontSize = 13.sp, maxLines = 3)
                        }
                    }
                }
            }
        }
    }
}


/** Everything watched to the end, newest first, grouped by day. */
@Composable
fun HistoryScreen(vm: AppViewModel) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val settings by vm.settings.collectAsState()
    val isTv = LocalIsTv.current
    val entries = remember(state) { com.ronimus.marquee.data.History.entries(state) }
    val byKey = remember(library) {
        HashMap<String, Pair<com.ronimus.marquee.model.Title, String?>>().apply {
            library.movies.forEach { m -> m.allFiles.forEach { put(it.key, m to null) } }
            library.shows.forEach { s -> s.episodes.forEach { put(it.file.key, s to it.code) } }
        }
    }
    val dayFmt = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL) }
    val timeFmt = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    val grouped = remember(entries) { entries.groupBy { dayFmt.format(java.util.Date(it.second.finishedMs)) } }
    val first = remember { FocusRequester() }

    LazyColumn(
        Modifier.fillMaxSize().background(Surface),
        contentPadding = if (isTv) androidx.compose.foundation.layout.PaddingValues(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)
            else androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Column {
                if (!isTv) TopNav(vm)
                Text("Watch history · ${settings.currentProfile.name}", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text("${entries.size} viewings. Recorded from build 87 on; earlier plays aren't listed.", color = TextDim, fontSize = 13.sp)
            }
        }
        if (entries.isEmpty()) item { Text("Nothing yet: films and episodes you watch to the end appear here.", color = TextDim, modifier = Modifier.padding(top = 12.dp)) }
        grouped.forEach { (day, list) ->
            item(key = "day:$day") { Text(day, color = Accent, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp)) }
            items(list, key = { it.first }) { (id, w) ->
                val (title, code) = byKey[w.fileKey] ?: (null to null)
                val isFirst = id == entries.firstOrNull()?.first
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Focusable(
                        onClick = { title?.let { vm.navigate(Screen.Details(it.id)) } }, shape = RoundedCornerShape(6.dp), focusScale = 1.0f,
                        modifier = Modifier.weight(1f).then(if (isFirst) Modifier.focusRequester(first) else Modifier),
                    ) { f ->
                        Row(Modifier.fillMaxWidth().background(if (f) Color(0x33FFFFFF) else Color(0xFF1E1E1E)).padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text((title?.displayTitle ?: w.fileKey.substringAfterLast('/')) + (code?.let { " · $it" } ?: ""), color = Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                            Text(timeFmt.format(java.util.Date(w.finishedMs)), color = TextDim)
                        }
                    }
                    TextButton(onClick = { vm.removeFromHistory(id) }) { Text("Remove", color = TextDim) }
                }
            }
        }
    }
    LaunchedEffect(entries.isNotEmpty()) { runCatching { first.requestFocus() } }
}
