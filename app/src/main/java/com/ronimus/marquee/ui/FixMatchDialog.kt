package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ronimus.marquee.data.RenamePlan
import com.ronimus.marquee.data.ShowRenamePlan
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.data.Tmdb
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Title
import kotlinx.coroutines.launch

private sealed interface FixStep {
    data object Search : FixStep
    data class Artwork(val title: Title, val posters: List<String>, val backdrops: List<String>) : FixStep
    data class Rename(val movie: Movie) : FixStep
    data class Preview(val movie: Movie, val plan: RenamePlan) : FixStep
    data class ShowRename(val show: Show) : FixStep
    data class ShowPreview(val show: Show, val plan: ShowRenamePlan) : FixStep
}

/**
 * Fix Match: search TMDB (or type a title by hand), apply it, then optionally rename the movie's
 * files on the NAS to "Title (Year)" and move them into their own folder.
 */
@Composable
fun FixMatchDialog(vm: AppViewModel, title: Title, initialQuery: String? = null, initialYear: Int? = null, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<FixStep>(FixStep.Search) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var query by remember { mutableStateOf(initialQuery ?: title.displayTitle) }
    var yearText by remember { mutableStateOf((if (initialQuery != null) initialYear else title.displayYear)?.toString() ?: "") }
    var results by remember { mutableStateOf<List<Tmdb.Candidate>?>(null) }
    var ownFolder by remember { mutableStateOf(true) }

    fun task(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            error = null
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName } finally { busy = false }
        }
    }

    fun search() = task { results = vm.searchMatches(title, query.trim(), yearText.trim().toIntOrNull()) }

    fun afterArtwork(updated: Title) {
        when (updated) {
            is Movie -> step = FixStep.Rename(updated)
            is Show -> step = FixStep.ShowRename(updated)
        }
    }

    suspend fun applied(updated: Title) {
        val tmdbId = updated.meta?.tmdbId ?: 0
        if (tmdbId > 0) {
            val (posters, backdrops) = runCatching { vm.artworkChoices(updated.id) }.getOrDefault(emptyList<String>() to emptyList())
            if (posters.size + backdrops.size > 1) { step = FixStep.Artwork(updated, posters, backdrops); return }
        }
        afterArtwork(updated)
    }

    LaunchedEffect(Unit) { if (vm.hasTmdbKey()) search() }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = {
            Text(when (step) {
                FixStep.Search -> "Fix info"
                is FixStep.Artwork -> "Choose artwork"
                is FixStep.Rename -> "Rename the files too?"
                is FixStep.Preview, is FixStep.ShowPreview -> "Check the changes"
                is FixStep.ShowRename -> "Tidy up the episode files?"
            })
        },
        text = {
            Column(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val s = step) {
                    FixStep.Search -> {
                        val fileName = when (title) {
                            is Movie -> title.file.fileName
                            is Show -> title.episodes.firstOrNull()?.file?.path?.substringBeforeLast('/')?.substringAfterLast('/') ?: title.title
                        }
                        Text("Choose info for \"$fileName\"", color = TextDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(query, { query = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(yearText, { yearText = it.filter(Char::isDigit).take(4) }, label = { Text("Year") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(100.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Search TMDB", null, { search() }, primary = true)
                            if ((title.meta?.tmdbId ?: 0) > 0) ActionButton("Change artwork", null, {
                                task {
                                    val (p, b) = vm.artworkChoices(title.id)
                                    step = FixStep.Artwork(title, p, b)
                                }
                            })
                            ActionButton("Use this title as typed", null, {
                                task { applied(vm.applyMatch(title.id, 0, query.trim(), yearText.trim().toIntOrNull())) }
                            })
                        }
                        val list = results
                        when {
                            busy -> CircularProgressIndicator(color = Accent)
                            list != null && list.isEmpty() -> Text("No matches. Try fewer words or remove the year.", color = TextDim)
                            list != null -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(list, key = { it.id }) { c ->
                                    CandidateCard(c, current = c.id == title.meta?.tmdbId) {
                                        task { applied(vm.applyMatch(title.id, c.id, c.title, c.year)) }
                                    }
                                }
                            }
                        }
                    }
                    is FixStep.Artwork -> {
                        var poster by remember(s) { mutableStateOf<String?>(null) }
                        var backdrop by remember(s) { mutableStateOf<String?>(null) }
                        if (s.posters.isNotEmpty()) {
                            Text("Poster", color = Color.White, fontWeight = FontWeight.SemiBold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(s.posters) { url ->
                                    ArtChoice(url.replace("/t/p/w500/", "/t/p/w185/"), 90.dp, 135.dp, selected = url == poster) { poster = url }
                                }
                            }
                        }
                        if (s.backdrops.isNotEmpty()) {
                            Text("Background", color = Color.White, fontWeight = FontWeight.SemiBold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(s.backdrops) { url ->
                                    ArtChoice(url.replace("/t/p/w1280/", "/t/p/w300/"), 192.dp, 108.dp, selected = url == backdrop) { backdrop = url }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Save artwork", null, {
                                task {
                                    vm.setArtwork(s.title.id, poster, backdrop, s.title.meta?.tmdbId)
                                    afterArtwork(vm.library.value.find(s.title.id) ?: s.title)
                                }
                            }, primary = poster != null || backdrop != null)
                            ActionButton("Keep current", null, { afterArtwork(s.title) })
                        }
                    }
                    is FixStep.Rename -> {
                        val base = com.ronimus.marquee.data.RenamePlanner.baseName(s.movie.displayTitle, s.movie.displayYear)
                        Text("Now matched as ${s.movie.displayTitle}${s.movie.displayYear?.let { " ($it)" } ?: ""}.", color = Color.White)
                        Text("Current file: ${s.movie.file.path}", color = TextDim, fontSize = 13.sp)
                        Text("Marquee can rename the video, its subtitles and its artwork to \"$base\" on the NAS.", color = TextDim, fontSize = 13.sp)
                        ActionButton(if (ownFolder) "☑ Put it in its own folder" else "☐ Put it in its own folder", null, { ownFolder = !ownFolder })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Preview changes", null, { task { step = FixStep.Preview(s.movie, vm.planRename(s.movie, ownFolder)) } }, primary = true)
                            ActionButton("Keep file names", null, { vm.showMessage("Updated ${s.movie.displayTitle}"); onClose() })
                        }
                        if (busy) CircularProgressIndicator(color = Accent)
                    }
                    is FixStep.ShowRename -> {
                        val base = com.ronimus.marquee.data.RenamePlanner.baseName(s.show.displayTitle, s.show.displayYear)
                        Text("Now matched as ${s.show.displayTitle}${s.show.displayYear?.let { " ($it)" } ?: ""}.", color = Color.White)
                        Text("Marquee can arrange all ${s.show.episodes.size} episodes as \"$base/Season 01/$base - S01E01 - Title\", moving subtitles and episode artwork along.", color = TextDim, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Preview changes", null, { task { step = FixStep.ShowPreview(s.show, vm.planShowRename(s.show)) } }, primary = true)
                            ActionButton("Keep file names", null, { vm.showMessage("Updated ${s.show.displayTitle}"); onClose() })
                        }
                        if (busy) CircularProgressIndicator(color = Accent)
                    }
                    is FixStep.ShowPreview -> {
                        val steps = s.plan.allSteps
                        if (s.plan.isNoOp) Text("The episodes already follow this layout.", color = Color.White)
                        else {
                            Text("${steps.size} change(s)", color = TextDim, fontSize = 13.sp)
                            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(steps) { m ->
                                    Column(Modifier.fillMaxWidth().background(SurfaceRaised, RoundedCornerShape(6.dp)).padding(10.dp)) {
                                        Text((if (m.isFolder) "Folder: " else "") + m.from, color = TextDim, fontSize = 12.sp)
                                        Text("→ " + m.to, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!s.plan.isNoOp) ActionButton("Rename on NAS", null, {
                                task {
                                    vm.executeShowRename(s.show, s.plan)
                                    vm.showMessage("Renamed ${steps.size} item(s)")
                                    onClose()
                                }
                            }, primary = true)
                            ActionButton("Back", null, { step = FixStep.ShowRename(s.show) })
                        }
                        if (busy) CircularProgressIndicator(color = Accent)
                    }
                    is FixStep.Preview -> {
                        if (s.plan.isNoOp) {
                            Text("The files already have the right names.", color = Color.White)
                        } else {
                            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(s.plan.moves) { m ->
                                    Column(Modifier.fillMaxWidth().background(SurfaceRaised, RoundedCornerShape(6.dp)).padding(10.dp)) {
                                        Text((if (m.isFolder) "Folder: " else "") + m.from, color = TextDim, fontSize = 12.sp)
                                        Text("→ " + m.to, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!s.plan.isNoOp) ActionButton("Rename on NAS", null, {
                                task {
                                    vm.executeRename(s.movie, s.plan)
                                    vm.showMessage("Renamed ${s.plan.moves.size} item(s)")
                                    onClose()
                                }
                            }, primary = true)
                            ActionButton("Back", null, { step = FixStep.Rename(s.movie) })
                        }
                        if (busy) CircularProgressIndicator(color = Accent)
                    }
                }
                error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun CandidateCard(c: Tmdb.Candidate, current: Boolean, onPick: () -> Unit) {
    Focusable(onClick = onPick, focusScale = 1.06f, shape = RoundedCornerShape(8.dp), modifier = Modifier.width(120.dp)) { focused ->
        Column(Modifier.width(120.dp).background(if (focused) Color(0x55FFFFFF) else SurfaceRaised)) {
            Box(Modifier.width(120.dp).height(180.dp).background(Color.DarkGray)) {
                c.poster?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (current) Text("Current", color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopEnd).background(Accent).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Column(Modifier.padding(6.dp)) {
                Text(c.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(c.year?.toString() ?: "—", color = TextDim, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ArtChoice(url: String, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, selected: Boolean, onPick: () -> Unit) {
    Focusable(onClick = onPick, focusScale = 1.06f, shape = RoundedCornerShape(6.dp)) { _ ->
        Box(Modifier.width(w).height(h).background(Color.DarkGray)) {
            AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (selected) Box(Modifier.fillMaxSize().background(Color(0x66E50914)), contentAlignment = Alignment.Center) {
                Text("✓", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
