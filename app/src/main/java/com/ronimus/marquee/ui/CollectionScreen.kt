package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ronimus.marquee.data.Rows

/** All films of one collection in release order, with "Play next" for the first unwatched. */
@Composable
fun CollectionScreen(vm: AppViewModel, id: String) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val collection = remember(library, state) { Rows.collections(library, state).firstOrNull { it.id == id } }
        ?: return EmptyState("Collection not found", "Its films may have been removed or re-matched.", "Back") { vm.back() }
    val isTv = LocalIsTv.current
    var renaming by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var choosingArt by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (choosingArt) CollectionArtDialog(vm, collection) { choosingArt = false }
    if (renaming) {
        var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(collection.name) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename collection") },
            text = { androidx.compose.material3.OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { if (name.isNotBlank()) vm.renameCollection(collection.id, name); renaming = false }) { Text("Save") } },
        )
    }
    val cardWidth = sized(110, 130, 140)
    val tmdbCollectionId = collection.id.removePrefix("tmdb:").toIntOrNull()?.takeIf { collection.id.startsWith("tmdb:") }
    var gap by remember { androidx.compose.runtime.mutableStateOf<com.ronimus.marquee.data.CollectionGaps.Gap?>(null) }
    LaunchedEffect(tmdbCollectionId) { gap = tmdbCollectionId?.let { vm.collectionGap(it, collection.name) } }
    val next = collection.titles.firstOrNull { !Rows.watched(it, state) } ?: collection.titles.firstOrNull()

    Box(Modifier.fillMaxSize().background(Surface)) {
        com.ronimus.marquee.data.TmdbImages.backdrop(collection.backdrop, isTv)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.3f)) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Surface))))
        val firstCard = remember { FocusRequester() }
        // Back from a film returns to the same poster (opening fresh highlights the first film).
        val memory = vm.homeMemory("collection:${collection.id}")
        val gridState = rememberRestoringGrid(memory)
        val restore = remember { FocusRequester() }
        LaunchedEffect(collection.id, collection.titles.isNotEmpty()) {
            if (collection.titles.isNotEmpty()) {
                kotlinx.coroutines.delay(50)
                if (collection.titles.none { it.id == memory.focusId } || runCatching { restore.requestFocus() }.isFailure) runCatching { firstCard.requestFocus() }
            }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(cardWidth.dp), Modifier.fillMaxSize(), state = gridState,
            contentPadding = if (isTv) PaddingValues(start = TV_SAFE_H, end = TV_SAFE_H, top = TV_SAFE_V, bottom = 48.dp)
                else PaddingValues(start = sized(16.dp, 32.dp, 32.dp), end = sized(16.dp, 32.dp, 32.dp), top = 12.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.statusBarsPadding()) {
                    TopNav(vm)
                    Text(collection.name, color = Color.White, fontSize = sized(24.sp, 30.sp, 34.sp), fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 12.dp))
                    Text("${collection.countLabel} in your library", color = TextDim, fontSize = 14.sp)
                    androidx.compose.foundation.layout.Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (next != null) ActionButton("Play ${next.displayTitle}", Icons.Filled.PlayArrow, { vm.play(next) }, primary = true)
                        if (collection.titles.count { it is com.ronimus.marquee.model.Movie } >= 2) ActionButton("Cinema Mode", null, { vm.startCinema(collection) })
                        if (collection.isUser) {
                            ActionButton(if (collection.onHome) "On Home ✓" else "Show on Home", null, { vm.setCollectionOnHome(collection.id, !collection.onHome) })
                        }
                        ActionButton("Artwork", null, { choosingArt = true })
                        if (collection.isUser) {
                            ActionButton("Rename", null, { renaming = true })
                            ActionButton("Delete collection", null, { vm.deleteCollection(collection.id) })
                        }
                    }
                    if (collection.titles.isEmpty()) Text("Empty — use \"Add to collection…\" on any movie or show.", color = TextDim)
                }
            }
            items(collection.titles, key = { it.id }) { m ->
                Column {
                    PosterCard(m, cardWidth.dp, progressFor(m, state), onClick = { vm.navigate(Screen.Details(m.id)) }, watched = isWatched(m, state),
                        onFocused = { memory.focusId = m.id },
                        // Opening a collection highlights its first film (doesn't open or play it).
                        modifier = Modifier
                            .then(if (m.id == collection.titles.first().id) Modifier.focusRequester(firstCard) else Modifier)
                            .then(if (m.id == memory.focusId) Modifier.focusRequester(restore) else Modifier))
                    Text(m.displayTitle, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    m.displayYear?.let { Text(it.toString(), color = TextDim, fontSize = 11.sp) }
                }
            }
            // TMDB collections: the films you don't have yet, and ones still to come.
            val g = gap
            if (g != null && (g.missing.isNotEmpty() || g.upcoming.isNotEmpty())) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Not in your library · you have ${g.owned} of ${g.owned + g.missing.size + g.upcoming.size}",
                        color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 16.dp),
                    )
                }
                items(g.missing + g.upcoming, key = { "gap:" + it.tmdbId }) { p ->
                    val upcoming = p in g.upcoming
                    Focusable(onClick = {}, shape = RoundedCornerShape(8.dp), focusScale = 1.04f) {
                        Column {
                            Box(Modifier.width(cardWidth.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222))) {
                                p.poster?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.45f)) }
                                Text(if (upcoming) "COMING" else "MISSING", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(if (upcoming) Color(0xFF1565C0) else Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                            Text(p.title, color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                            Text(if (upcoming) p.releaseDate.ifEmpty { "Date TBA" } else (p.year?.toString() ?: ""), color = TextDim, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
