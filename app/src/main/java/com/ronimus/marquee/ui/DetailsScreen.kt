package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.player.PlayerChoice

@Composable
fun DetailsScreen(vm: AppViewModel, titleId: String) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val settings by vm.settings.collectAsState()
    val title = library.find(titleId) ?: return EmptyState("Title not found", "It may have been removed from your NAS.", "Back") { vm.back() }
    val isTv = LocalIsTv.current
    val target = remember(title, state) { Rows.playTarget(title, state) }
    val playFocus = remember { FocusRequester() }

    val show = title as? Show
    var fixing by remember { mutableStateOf(false) }
    var season by remember(titleId) { mutableIntStateOf(target.episode?.season ?: show?.seasons?.firstOrNull() ?: 1) }

    Box(Modifier.fillMaxSize().background(Surface)) {
        val image = title.backdropUrl
        if (image != null) {
            AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(if (isTv) 420.dp else 280.dp))
        }
        Box(Modifier.fillMaxWidth().height(if (isTv) 420.dp else 280.dp).background(heroSideGradient))
        Box(Modifier.fillMaxWidth().height(if (isTv) 420.dp else 280.dp).background(heroGradient))

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 48.dp)) {
            item { TopNav(vm, modifier = Modifier.statusBarsPadding().padding(bottom = if (isTv) 60.dp else 100.dp)) }
            item {
                Column(Modifier.fillMaxWidth(if (isTv) 0.6f else 1f)) {
                    Text(title.displayTitle, color = Color.White, fontSize = if (isTv) 40.sp else 28.sp, fontWeight = FontWeight.Black)
                    Text(title.subtitleLine(), color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                    title.meta?.overview?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Color.White, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp), maxLines = if (isTv) 5 else 8, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            item {
                val resumeLabel = when {
                    target.startMs > 0 && target.episode != null -> "Resume ${target.episode.code}"
                    target.startMs > 0 -> "Resume"
                    target.episode != null -> "Play ${target.episode.code}"
                    else -> "Play"
                }
                val external = settings.externalPlayer.takeIf { it != PlayerChoice.BUILT_IN && it != PlayerChoice.ASK }
                LazyRow(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { ActionButton(resumeLabel, Icons.Filled.PlayArrow, { vm.play(title) }, primary = true, modifier = Modifier.focusRequester(playFocus)) }
                    if (target.startMs > 0) item { ActionButton("Start over", Icons.Filled.Refresh, { vm.play(title, fromStart = true) }) }
                    if (external != null && settings.player != external) item { ActionButton("Play in ${external.label}", null, { vm.play(title, choice = external) }) }
                    item { ActionButton("Play with…", null, { vm.play(title, choice = PlayerChoice.ASK) }) }
                    item {
                        val fav = state.isFavorite(title.id)
                        ActionButton(if (fav) "In My List" else "My List", if (fav) Icons.Filled.Check else Icons.Filled.Add, { vm.toggleFavorite(title.id) })
                    }
                    item {
                        val watched = isWatched(title, state)
                        ActionButton(if (watched) "Mark unwatched" else "Mark watched", null, { vm.setWatched(title, !watched) })
                    }
                    item { ActionButton(if (title is Movie) "Fix match / rename" else "Fix match", null, { fixing = true }) }
                }
                LaunchedEffect(titleId) { runCatching { playFocus.requestFocus() } }
            }
            if (title is Movie) {
                item {
                    Text(
                        "${title.file.fileName}  ·  ${formatSize(title.file.size)}" + if (title.file.subtitles.isNotEmpty()) "  ·  ${title.file.subtitles.size} subtitle file(s)" else "",
                        color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 20.dp),
                    )
                }
            }
            if (show != null) {
                item {
                    LazyRow(Modifier.padding(top = 28.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(show.seasons) { s ->
                            Focusable(onClick = { season = s }, shape = RoundedCornerShape(16.dp), onFocused = if (isTv) ({ season = s }) else null) { focused ->
                                Text(
                                    if (s == 0) "Specials" else "Season $s",
                                    color = if (s == season || focused) Color.Black else Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.background(if (focused) Color.White else if (s == season) Color(0xFFDDDDDD) else Color(0x33FFFFFF))
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
                items(show.episodes.filter { it.season == season }, key = { it.file.key }) { ep ->
                    EpisodeRow(ep, state.progress[ep.file.key], isTv, onPlay = { vm.play(show, episode = ep) })
                }
            }
        }
    }
    if (fixing) FixMatchDialog(vm, title) { fixing = false }
}

@Composable
private fun EpisodeRow(ep: Episode, progress: com.ronimus.marquee.model.Progress?, isTv: Boolean, onPlay: () -> Unit) {
    Focusable(onClick = onPlay, focusScale = 1.02f, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else Color.Transparent).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (isTv) 200.dp else 140.dp).height(if (isTv) 112.dp else 79.dp).background(SurfaceRaised)) {
                ep.still?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                when {
                    progress?.watched == true -> Text("✓ Watched", color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopEnd).background(Color(0xAA000000)).padding(4.dp))
                    progress?.inProgress == true -> ProgressBar(progress.fraction, Modifier.align(Alignment.BottomStart))
                }
            }
            Column(Modifier.padding(start = 16.dp).weight(1f)) {
                Text("${ep.episode}. ${ep.name ?: ep.file.fileName}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ep.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = TextDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

private fun isWatched(title: Title, state: com.ronimus.marquee.model.UserState): Boolean = when (title) {
    is Movie -> state.progress[title.file.key]?.watched == true
    is Show -> title.episodes.all { state.progress[it.file.key]?.watched == true }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    else -> "$bytes B"
}
