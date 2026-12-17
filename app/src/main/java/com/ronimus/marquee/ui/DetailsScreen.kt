package com.ronimus.marquee.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.ronimus.marquee.data.MediaTags
import com.ronimus.marquee.data.PlayTarget
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.data.SeasonBrowse
import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.localExtras
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.player.PlayerChoice
import com.ronimus.marquee.player.PlayerOption
import com.ronimus.marquee.data.defaultPlayer
import com.ronimus.marquee.data.externalOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private data class SeasonOpenRequest(val season: Int, val pickerIndex: Int)

@Composable
fun DetailsScreen(vm: AppViewModel, titleId: String) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val settings by vm.settings.collectAsState()
    val title = library.find(titleId) ?: run {
        // Renamed or re-matched: follow it to its new id instead of showing "not found".
        val moved = vm.redirect(titleId)
        if (moved != null && moved != titleId) {
            LaunchedEffect(moved) { vm.replaceTop(Screen.Details(moved)) }
            return
        }
        return EmptyState("Title not found", "It may have been removed or renamed on your NAS. A rescan will pick it up.", "Back") { vm.back() }
    }
    val isTv = LocalIsTv.current
    val context = LocalContext.current
    val target = remember(title, state) { Rows.playTarget(title, state) }
    val similar = remember(title, library, state) { Rows.similar(title, library, state) }
    val playFocus = remember(titleId) { FocusRequester() }
    var initialFocusApplied by remember(titleId) { mutableStateOf(false) }
    val versionFocus = remember(titleId) { FocusRequester() }
    val badgeFocus = remember(titleId) { FocusRequester() }
    var confirmRemove by remember(titleId) { mutableStateOf(false) }
    var fixing by remember { mutableStateOf(false) }
    var collecting by remember { mutableStateOf(false) }
    // Opened from the poster menu with a job to do: Fix Info / artwork, or Add to collection.
    LaunchedEffect(titleId) {
        when (vm.takeDetailsAction(titleId)) {
            "fix" -> fixing = true
            "collect" -> collecting = true
        }
    }
    if (confirmRemove) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove from Continue Watching?") },
            text = { Text("Your saved playback position will be kept.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmRemove = false; vm.dismissFromContinue(title.id) }) { Text("Remove") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
    var missingOpen by remember(title.id) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val collection = remember(title, library, state) { Rows.collectionOf(title, library, state) }
    val show = title as? Show
    var episodeMenu by remember(titleId) { mutableStateOf<Episode?>(null) }
    var catchUp by remember(titleId) { mutableStateOf<Pair<Episode, List<Episode>>?>(null) }
    var requestedSeason by remember(titleId) { mutableStateOf(target.episode?.season ?: show?.seasons?.firstOrNull()) }
    // Resolve the active season in composition, not inside the lazy list's deferred item builder.
    val browse = remember(show, requestedSeason, target.episode?.season) {
        show?.let { SeasonBrowse.resolve(it, requestedSeason, target.episode?.season) }
    }
    val season = browse?.season
    val seasonEpisodes = browse?.episodes.orEmpty()
    val detailsList = rememberLazyListState()
    val firstEpisodeFocus = remember(titleId) { FocusRequester() }
    var openSeason by remember(titleId) { mutableStateOf<SeasonOpenRequest?>(null) }

    // OK/tap also opens the selected list, even if this season was already selected.
    LaunchedEffect(titleId, openSeason, season) {
        val request = openSeason ?: return@LaunchedEffect
        if (request.season != season || seasonEpisodes.isEmpty()) {
            openSeason = null
            return@LaunchedEffect
        }
        val pickerIndex = detailsList.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == "season-picker" }?.index ?: request.pickerIndex
        val headerIndex = pickerIndex + 1
        detailsList.scrollToItem(headerIndex)
        if (isTv) {
            // If the first episode does not fit below the header, bring it into composition.
            val firstKey = seasonEpisodes.first().file.key
            if (detailsList.layoutInfo.visibleItemsInfo.none { it.key == firstKey }) {
                detailsList.scrollToItem(headerIndex + 1)
            }
            withFrameNanos { }
            try {
                firstEpisodeFocus.requestFocus()
            } catch (e: IllegalStateException) {
                android.util.Log.w("Marquee", "Season selected but first episode focus unavailable", e)
            }
        }
        if (openSeason === request) openSeason = null
    }

    LaunchedEffect(titleId) { vm.loadExtras(titleId) }

    var scores by remember(titleId) { mutableStateOf<com.ronimus.marquee.data.OmdbRatings?>(null) }
    LaunchedEffect(titleId) { scores = vm.externalRatings(title) }

    // Tint the page with the poster's colour, as Nova does.
    var tint by remember(titleId) { mutableStateOf(Color(0xFF1E1E1E)) }
    val tintAnimated by animateColorAsState(tint, tween(600), label = "tint")
    LaunchedEffect(title.posterUrl) { posterTint(context, title.posterUrl)?.let { tint = it } }

    Box(Modifier.fillMaxSize().background(Surface)) {
        AsyncImage(com.ronimus.marquee.data.TmdbImages.backdrop(title.backdropUrl, isTv), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.35f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tintAnimated.copy(alpha = 0.75f), Surface.copy(alpha = 0.92f), Surface))))

        LazyColumn(Modifier.fillMaxSize(), state = detailsList, contentPadding = if (isTv) PaddingValues(start = TV_SAFE_H, end = TV_SAFE_H, top = TV_SAFE_V, bottom = 48.dp)
        else sized(PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 48.dp), PaddingValues(start = 32.dp, end = 32.dp, top = 12.dp, bottom = 48.dp), PaddingValues())) {
            item { TopNav(vm, modifier = Modifier.statusBarsPadding().padding(bottom = 12.dp)) }

            // Header panel: poster, facts, badges, synopsis, actions.
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(lerp(tintAnimated, Color.Black, 0.25f).copy(alpha = 0.85f))) {
                    Row(Modifier.padding(20.dp)) {
                        Box(Modifier.width(sized(110.dp, 160.dp, 190.dp)).height(sized(165.dp, 240.dp, 285.dp)).clip(RoundedCornerShape(8.dp)).background(SurfaceRaised)) {
                            AsyncImage(com.ronimus.marquee.data.TmdbImages.largePoster(title.posterUrl, isTv), title.displayTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Column(Modifier.padding(start = 20.dp).weight(1f)) {
                            // The header must fit above the buttons on a TV, or focusing Play scrolls the page:
                            // long titles get a smaller size, and every extra header line takes one off the synopsis.
                            val longTitle = title.displayTitle.length > 32
                            var titleLines by remember(titleId) { mutableIntStateOf(1) }
                            var factLines by remember(titleId) { mutableIntStateOf(1) }
                            // A logo stands in for a two-line title in the fitting below.
                            TitleLogo(vm, title, maxWidth = sized(260.dp, 340.dp, 400.dp), maxHeight = sized(64.dp, 84.dp, 100.dp), onLogoShown = { if (it) titleLines = 2 }) {
                                Text(title.displayTitle, color = Color.White, fontSize = if (longTitle) sized(22.sp, 26.sp, 30.sp) else sized(24.sp, 30.sp, 36.sp), fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    lineHeight = if (longTitle) sized(26.sp, 30.sp, 34.sp) else androidx.compose.ui.unit.TextUnit.Unspecified,
                                    onTextLayout = { titleLines = it.lineCount })
                            }
                            FactsLine(title, target, state, scores, onLines = { factLines = it })
                            Badges(vm, title, badgeFocus, versionFocus)
                            if (title is Show) {
                                var statusLine by remember(title.id) { mutableStateOf<String?>(null) }
                                LaunchedEffect(title.id) { statusLine = vm.showStatusLine(title) }
                                statusLine?.let { Text(it, color = Color(0xFF90CAF9), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)) }
                            }
                            title.meta?.tagline?.let { Text(it, color = Color(0xFFEEEEEE), fontStyle = FontStyle.Italic, fontSize = 14.sp, maxLines = if (isTv) 1 else 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp)) }
                            val extraLines = (titleLines - 1) + (factLines - 1)
                            title.meta?.overview?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = Color.White, fontSize = 15.sp, lineHeight = 21.sp, maxLines = if (isTv) (6 - extraLines).coerceAtLeast(3) else 10, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                    // Next film in its collection by year, preferring one you haven't watched.
                    val nextInSeries = remember(collection, title, state) { Rows.nextInCollection(title, collection, state) }
                    ActionStrip(vm, title, target, settings.defaultPlayer(), settings.externalOption(), state, playFocus, context,
                        versionFocus = versionFocus,
                        badgeFocus = badgeFocus,
                        onRemove = { confirmRemove = true },
                        nextInSeries = nextInSeries,
                        onMissing = { missingOpen = true },
                        onCollect = { collecting = true },
                        // Kids profiles can play and add to My List, but not change or delete anything.
                        kids = settings.currentProfile.kids,
                        onDelete = if (title is Movie && !settings.currentProfile.kids) ({ deleting = true }) else null,
                    ) { fixing = true }
                }
                LaunchedEffect(titleId) {
                    if (!initialFocusApplied) {
                        kotlinx.coroutines.delay(80)
                        initialFocusApplied = true
                        runCatching { playFocus.requestFocus() }
                    }
                }
            }

            if (collection != null) {
                item {
                    Focusable(onClick = { vm.navigate(Screen.Collection(collection.id)) }, focusScale = 1.02f, modifier = Modifier.fillMaxWidth().padding(top = 18.dp)) { focused ->
                        Row(Modifier.fillMaxWidth().background(if (focused) Color(0x55FFFFFF) else Color(0x33000000), RoundedCornerShape(10.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Part of the ${collection.name}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("${collection.countLabel} in your library  ›", color = TextDim, fontSize = 14.sp)
                        }
                    }
                }
            }

            val meta = title.meta
            val cast = meta?.cast.orEmpty()
            if (meta?.director != null || cast.isNotEmpty()) {
                item {
                    Section("Cast & crew") {
                        meta?.director?.let { InfoLine(if (title is Show) "Created by" else "Director", it) }
                        if (meta?.people.isNullOrEmpty() && cast.isNotEmpty()) InfoLine("Starring", cast.joinToString(", "))
                    }
                }
            }
            // Cast you can open: each person's page lists what of theirs is in your library.
            val people = meta?.people.orEmpty()
            if (people.isNotEmpty()) item {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(people.size) { i ->
                        val p = people[i]
                        Focusable(onClick = { vm.navigate(Screen.Person(p.id, p.name)) }, shape = RoundedCornerShape(10.dp), focusScale = 1.06f) {
                            Column(Modifier.width(96.dp).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(84.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFF333333)), contentAlignment = Alignment.Center) {
                                    if (p.photo != null) coil.compose.AsyncImage(p.photo, p.name, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    else Text(p.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Text(p.name, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                                p.character?.let { Text(it, color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                            }
                        }
                    }
                }
            }

            // Local extras: trailers, featurettes and deleted scenes kept beside the film on the NAS.
            val extras = title.localExtras
            if (extras.isNotEmpty()) item {
                Column(Modifier.padding(top = 18.dp)) {
                    Text("Extras · ${extras.size}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(extras, key = { it }) { path ->
                            Focusable(onClick = { vm.playExtra(title, path) }, shape = RoundedCornerShape(8.dp), focusScale = 1.06f) {
                                Box(
                                    Modifier.width(220.dp).height(124.dp).clip(RoundedCornerShape(8.dp))
                                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF2A2A2A), Color(0xFF141414)))),
                                ) {
                                    title.backdropUrl?.let {
                                        coil.compose.AsyncImage(it, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, alpha = 0.35f, modifier = Modifier.fillMaxSize())
                                    }
                                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(36.dp))
                                    Text(
                                        com.ronimus.marquee.data.FilenameParser.extraLabel(path), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (title is Movie) {
                item {
                    Section("Subtitles") {
                        if (title.file.subtitles.isEmpty()) {
                            Text("No external subtitle files. Embedded tracks appear in the player's Options.", color = TextDim, fontSize = 13.sp)
                        } else {
                            Text("EXTERNAL", color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            title.file.subtitles.forEach { Text(it.substringAfterLast('/'), color = Color.White, fontSize = 14.sp) }
                        }
                    }
                }
                item {
                    Section("File") {
                        InfoLine("Name", title.file.fileName)
                        InfoLine("Size", formatSize(title.file.size))
                        InfoLine("Location", "\\\\${title.file.host}\\${title.file.share}\\" + title.file.path.substringBeforeLast('/', "").replace('/', '\\'))
                    }
                }
            }

            if (show != null && season != null) {
                item(key = "season-picker") {
                    // Season posters (TMDB) with progress under each; the show's own poster where a season has none.
                    val seasonArt by vm.seasonPosters.collectAsState()
                    LaunchedEffect(show.id) { vm.requestSeasonPosters(show) }
                    val posters = seasonArt.byShow[show.id].orEmpty()
                    val w = sized(78.dp, 92.dp, 100.dp)
                    LazyRow(Modifier.padding(top = 24.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp)) {
                        items(show.seasons, key = { it }) { s ->
                            val eps = show.episodes.filter { it.season == s }
                            val seen = eps.count { state.progress[it.file.key]?.watched == true }
                            val selected = s == season
                            Focusable(
                                onClick = {
                                    requestedSeason = s
                                    val pickerIndex = detailsList.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == "season-picker" }?.index
                                    if (pickerIndex != null) openSeason = SeasonOpenRequest(s, pickerIndex)
                                },
                                shape = RoundedCornerShape(8.dp),
                                focusScale = 1.04f,
                            ) { focused ->
                                Column(Modifier.width(w)) {
                                    Box(
                                        Modifier.width(w).height(w * 1.5f).clip(RoundedCornerShape(8.dp)).background(SurfaceRaised)
                                            .then(if (selected && !focused) Modifier.border(2.dp, Accent, RoundedCornerShape(8.dp)) else Modifier),
                                    ) {
                                        (posters[s] ?: show.posterUrl)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                                        if (seen > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
                                            Box(Modifier.fillMaxHeight().fillMaxWidth(seen.toFloat() / eps.size.coerceAtLeast(1)).background(Accent))
                                        }
                                    }
                                    Text(
                                        if (s == 0) "Specials" else "Season $s",
                                        color = if (selected) Color.White else TextDim, fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                    Text(
                                        when { seen == eps.size -> "✓ Watched"; seen > 0 -> "$seen of ${eps.size}"; else -> "${eps.size} episodes" },
                                        color = TextDim, fontSize = 11.sp, maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "season-episodes-header") {
                    // The selected season is explicit, including after scrolling past the posters.
                    val allSeen = seasonEpisodes.isNotEmpty() && seasonEpisodes.all { state.progress[it.file.key]?.watched == true }
                    Column(Modifier.padding(bottom = 4.dp)) {
                        Text(
                            "${if (season == 0) "Specials" else "Season $season"} · ${seasonEpisodes.size} episodes",
                            color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        ActionButton(if (allSeen) "Mark season unwatched" else "Mark season watched", null, { vm.setEpisodesWatched(seasonEpisodes, !allSeen) })
                    }
                }
                if (!isTv) item {
                    SeasonDownloadButtons(vm, show, season) { f -> state.progress[f.key]?.watched == true }
                }
                items(seasonEpisodes, key = { it.file.key }) { ep ->
                    EpisodeRow(
                        ep, state.progress[ep.file.key], isTv,
                        playFocus = if (isTv && ep == seasonEpisodes.firstOrNull()) firstEpisodeFocus else null,
                        onPlay = { vm.play(show, episode = ep) },
                        onToggleWatched = {
                            val nowWatched = state.progress[ep.file.key]?.watched != true
                            vm.setEpisodeWatched(ep, nowWatched)
                            // Marking one watched: offer the unwatched episodes before it too ("I'm up to here").
                            if (nowWatched) {
                                val earlier = show.episodes.takeWhile { it != ep }.filter { it.season > 0 && state.progress[it.file.key]?.watched != true }
                                if (earlier.isNotEmpty()) catchUp = ep to earlier
                            }
                        },
                        download = if (isTv) null else ({ EpisodeDownloadButton(vm, show, ep.file) }),
                        onMenu = { episodeMenu = ep },
                    )
                }
            }

            if (similar.isNotEmpty()) {
                item {
                    Column(Modifier.padding(top = 28.dp)) {
                        Text("More like this in your library", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(similar, key = { it.id }) { t ->
                                PosterCard(t, sized(100.dp, 120.dp, 120.dp), progressFor(t, state), onClick = { vm.replaceTop(Screen.Details(t.id)) }, watched = isWatched(t, state))
                            }
                        }
                    }
                }
            }
        }
    }
    if (fixing) FixMatchDialog(vm, title) { fixing = false }
    if (collecting) AddToCollectionDialog(vm, title.id, state) { collecting = false }
    if (missingOpen && title is Show) MissingEpisodesDialog(vm, title) { missingOpen = false }
    val menuShow = title as? Show
    if (menuShow != null) episodeMenu?.let { ep ->
        val p = state.progress[ep.file.key]
        val idx = menuShow.episodes.indexOf(ep)
        val upTo = menuShow.episodes.take(idx + 1).filter { it.season > 0 || it == ep }
        val fromHere = menuShow.episodes.drop(idx)
        androidx.compose.ui.window.Dialog(onDismissRequest = { episodeMenu = null }) {
            val menuFirst = remember { FocusRequester() }
            Column(Modifier.ignoreHeldOk().width(440.dp).background(Color(0xFF1C1C1C), RoundedCornerShape(12.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${ep.code}" + (ep.name?.let { " · $it" } ?: ""), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
                SettingRow(if (p?.inProgress == true) "Resume" else "Play", "", Modifier.focusRequester(menuFirst)) { episodeMenu = null; vm.play(menuShow, episode = ep) }
                if (p?.inProgress == true) SettingRow("Play from the beginning", "") { episodeMenu = null; vm.play(menuShow, episode = ep, fromStart = true) }
                SettingRow(if (p?.watched == true) "Mark unwatched" else "Mark watched", "Just this episode") { episodeMenu = null; vm.setEpisodeWatched(ep, p?.watched != true) }
                if (idx > 0) SettingRow("Watched up to here", "Marks this and the ${upTo.size - 1} before it watched") { episodeMenu = null; vm.setEpisodesWatched(upTo, true) }
                if (idx < menuShow.episodes.lastIndex) SettingRow("Unwatched from here", "Marks this and the ${fromHere.size - 1} after it unwatched") { episodeMenu = null; vm.setEpisodesWatched(fromHere, false) }
            }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(50); runCatching { menuFirst.requestFocus() } }
        }
    }
    catchUp?.let { (ep, earlier) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { catchUp = null },
            title = { Text("Mark earlier episodes too?") },
            text = { Text("${earlier.size} episode${if (earlier.size == 1) "" else "s"} before ${ep.code} ${if (earlier.size == 1) "isn't" else "aren't"} marked watched. Mark ${if (earlier.size == 1) "it" else "them"} watched as well, so Continue Watching picks up after ${ep.code}?") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.setEpisodesWatched(earlier, true); catchUp = null }) { Text("Mark ${earlier.size} more") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { catchUp = null }) { Text("Just this one") } },
        )
    }

    // Two confirmations before anything is deleted from the NAS.
    if (deleting && title is Movie) DeleteMovieDialog(vm, title) { deleting = false }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun FactsLine(title: Title, target: PlayTarget, state: com.ronimus.marquee.model.UserState, scores: com.ronimus.marquee.data.OmdbRatings?, onLines: (Int) -> Unit = {}) {
    val meta = title.meta
    val context = LocalContext.current
    // Wraps onto a second line when it doesn't fit, rather than squeezing the last chip into a column.
    val rowHeight = with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.roundToPx() }
    androidx.compose.foundation.layout.FlowRow(
        Modifier.padding(top = 8.dp).onSizeChanged { onLines(((it.height + rowHeight / 2) / rowHeight).coerceAtLeast(1)) },
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        title.displayYear?.let { Text(it.toString(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        meta?.runtimeMin?.let { Text(if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m", color = Color.White, fontSize = 15.sp) }
        // "Ends at 9:42 PM" if started now (or resumed from where you left off).
        if (title is Movie) meta?.runtimeMin?.takeIf { it > 0 }?.let { min ->
            val left = (min * 60_000L - target.startMs).coerceAtLeast(60_000L)
            val endsAt = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(System.currentTimeMillis() + left))
            Text("Ends at $endsAt", color = TextDim, fontSize = 15.sp)
        }
        if (title is Show) Text("${title.seasons.size} season(s) · ${title.episodes.size} episodes", color = Color.White, fontSize = 15.sp)
        meta?.rating?.let { Text("★ %.1f".format(it), color = Color.White, fontSize = 15.sp) }
        // From OMDb, when a key is set: IMDb, Rotten Tomatoes (critics) and Metacritic.
        scores?.imdb?.let { Chip("IMDb $it", outlined = true) }
        scores?.rottenTomatoes?.let { Chip("RT $it", outlined = true) }
        scores?.metacritic?.let { Chip("Metacritic $it", outlined = true) }
        meta?.certification?.let { Chip(it, outlined = true) }
        // Films: how often and when it was last watched, from the watch history.
        if (title is Movie) {
            val keys = title.allFiles.map { it.key }.toSet()
            val views = com.ronimus.marquee.data.History.entries(state).filter { it.second.fileKey in keys }
            if (views.isNotEmpty()) {
                val last = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(views.first().second.finishedMs))
                Text((if (views.size > 1) "Watched ${views.size}× · " else "Watched ") + last, color = TextDim, fontSize = 15.sp)
            }
        }
    }
    meta?.genres?.takeIf { it.isNotEmpty() }?.let {
        Text(it.joinToString(" · "), color = Color(0xFFDDDDDD), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun Badges(vm: AppViewModel, title: Title, badgeFocus: FocusRequester, versionFocus: FocusRequester) {
    // Labels read from the file itself (exact: Dolby Vision, HDR10, Atmos, TrueHD 7.1…); the file name's
    // tags stand in until that read finishes, and for files it can't read.
    val file = when (title) {
        is Movie -> title.file
        is Show -> title.episodes.firstOrNull()?.file
    }
    var read by remember(title.id) { mutableStateOf(file?.let { vm.cachedProbedTags(it) }) }
    if (file != null && read == null && file.host != com.ronimus.marquee.smb.LocalFs.HOST) LaunchedEffect(title.id) { read = runCatching { vm.probedTags(file) }.getOrNull() }
    val tags = read?.takeIf { it.isNotEmpty() } ?: file?.let { MediaTags.parse(it.fileName) }.orEmpty()
    // Make the available versions directly selectable, including when Resume skips the picker.
    val movie = (title as? Movie)?.takeIf { it.versions.isNotEmpty() }
    var probed by remember(title.id) { mutableStateOf<List<String>?>(null) }
    if (movie != null) LaunchedEffect(title.id) { probed = runCatching { vm.versionLabels(movie) }.getOrNull() }
    val versions = probed ?: movie?.allFiles?.map { vm.cachedVersionLabel(it) }.orEmpty()
    if (tags.isEmpty() && versions.isEmpty()) return
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (movie != null && versions.isNotEmpty()) {
            Focusable(onClick = { vm.selectVersion(movie) }, shape = RoundedCornerShape(5.dp), focusScale = 1.02f,
                modifier = Modifier.focusRequester(badgeFocus)) { focused ->
                Text("${versions.size} versions: ${versions.joinToString(", ")}  ›",
                    color = if (focused) Color.Black else Color.White,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                    modifier = Modifier.background(if (focused) Color.White else Color(0x33FFFFFF)).padding(horizontal = 7.dp, vertical = 2.dp))
            }
        }
        tags.forEach { Chip(it, outlined = false) }
    }
}

@Composable
private fun Chip(text: String, outlined: Boolean) {
    Text(
        text,
        color = if (outlined) Color.White else Color(0xFF222222),
        fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
        modifier = Modifier
            .background(if (outlined) Color(0x33FFFFFF) else Color(0xFFEDEDED), RoundedCornerShape(5.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun ActionStrip(
    vm: AppViewModel,
    title: Title,
    target: PlayTarget,
    defaultPlayer: PlayerOption,
    externalPlayer: PlayerOption,
    state: UserState,
    playFocus: FocusRequester,
    context: Context,
    versionFocus: FocusRequester,
    badgeFocus: FocusRequester,
    onRemove: () -> Unit,
    nextInSeries: Title? = null,
    onMissing: () -> Unit = {},
    onCollect: () -> Unit = {},
    onDelete: (() -> Unit)? = null,
    kids: Boolean = false,
    onFix: () -> Unit,
) {
    val ep = target.episode
    val resumeLabel = when {
        target.startMs > 0 && ep != null -> "Resume ${ep.code}"
        target.startMs > 0 -> "Resume"
        ep != null -> "Play ${ep.code}"
        else -> "Play"
    }
    val trailer = title.meta?.trailerKey
    val onTv = LocalIsTv.current
    LazyRow(
        Modifier.fillMaxWidth().background(Color(0x40000000)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val multiple = title is Movie && title.versions.isNotEmpty()
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(resumeLabel, Icons.Filled.PlayArrow, { vm.play(title) }, primary = true,
                    modifier = Modifier.focusRequester(playFocus).then(if (multiple) Modifier.focusProperties { right = versionFocus } else Modifier))
                if (title is Movie && multiple) ActionButton("Select Version", null, { vm.selectVersion(title) },
                    modifier = Modifier.focusRequester(versionFocus).focusProperties { left = playFocus })
            }
        }
        if (target.startMs > 0) item { ActionButton("Start over", Icons.Filled.Refresh, { vm.play(title, fromStart = true) }) }
        if (target.startMs > 0) item {
            val dismissed = state.dismissed[title.id]?.takeIf { it.on }?.updatedMs ?: 0L
            val saved = state.progress[target.file.key]
            if (saved != null && saved.updatedMs <= dismissed) {
                ActionButton("Restore to Continue", null, { vm.restoreToContinue(title.id) })
            } else {
                ActionButton("Remove from Continue", null, onRemove)
            }
        }
        if (title is Show && title.episodes.size > 2) item { ActionButton("Shuffle", null, { vm.shuffle(title) }) }
        if (nextInSeries != null) item {
            ActionButton("Next: ${nextInSeries.displayTitle}" + (nextInSeries.displayYear?.let { " ($it)" } ?: ""), null,
                { vm.navigate(Screen.Details(nextInSeries.id)) })
        }
        if (trailer != null) item { ActionButton("Trailer", null, { openTrailer(context, trailer) }) }
        // Phones and tablets: keep a copy for watching away from the NAS (films; episodes have their own buttons).
        if (title is Movie && !onTv) item { DownloadButton(vm, title, target.file) }
        // Phones and tablets: start it on the TV instead (Marquee open there, paired once).
        if (!onTv) item { PlayOnTvButton(vm, title) }
        item { ActionButton("Select Player", null, { vm.play(title, option = PlayerOption(PlayerChoice.ASK)) }) }
        item {
            val fav = state.isFavorite(title.id)
            ActionButton(if (fav) "In My List" else "My List", if (fav) Icons.Filled.Check else Icons.Filled.Add, { vm.toggleFavorite(title.id) })
        }
        item {
            val watched = isWatched(title, state)
            ActionButton(if (watched) "Mark unwatched" else "Mark watched", null, { vm.setWatched(title, !watched) })
        }
        if (title is Show) item { ActionButton("Missing episodes", null, onMissing) }
        item { ActionButton("Add to collection…", null, onCollect) }
        if (!kids) item { ActionButton("Fix Info", null, onFix) }
        if (onDelete != null) item { ActionButton("Delete…", null, onDelete) }
        item {
            ActionButton("Hide", null, {
                vm.setHidden(title.id, true)
                vm.showMessage("${title.displayTitle} hidden. Settings → Show hidden titles brings it back.")
                vm.back()
            })
        }
    }
}

@Composable
private fun Section(heading: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp).background(Color(0x33000000), RoundedCornerShape(10.dp)).padding(16.dp)) {
        Text(heading, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(label, color = TextDim, fontSize = 14.sp, modifier = Modifier.width(110.dp))
        Text(value, color = Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun EpisodeRow(
    ep: Episode, progress: Progress?, isTv: Boolean, onPlay: () -> Unit, onToggleWatched: () -> Unit,
    /** Hold OK (or long-press): the episode's own menu. */
    onMenu: (() -> Unit)? = null,
    /** Phones and tablets: a download button for this episode. */
    download: (@Composable () -> Unit)? = null,
    playFocus: FocusRequester? = null,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val playModifier = Modifier.weight(1f).then(if (playFocus != null) Modifier.focusRequester(playFocus) else Modifier)
        Focusable(onClick = onPlay, focusScale = 1.02f, onLongClick = onMenu, modifier = playModifier) { focused ->
            Row(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else Color.Transparent).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(sized(120.dp, 180.dp, 200.dp)).height(sized(68.dp, 101.dp, 112.dp)).background(SurfaceRaised)) {
                    ep.still?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    when {
                        progress?.watched == true -> Text("✓ Watched", color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopEnd).background(Color(0xAA000000)).padding(4.dp))
                        progress?.inProgress == true -> ProgressBar(progress.fraction, Modifier.align(Alignment.BottomStart))
                    }
                }
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text("${ep.episode}. ${ep.name ?: "Episode ${ep.episode}"}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (ep.name == null) Text(ep.file.fileName, color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ep.overview?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = TextDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        Focusable(onClick = onToggleWatched, shape = RoundedCornerShape(20.dp), modifier = Modifier.padding(start = 8.dp)) { focused ->
            Text(
                if (progress?.watched == true) "✓" else "○",
                color = if (focused) Color.Black else Color.White, fontSize = 18.sp,
                modifier = Modifier.background(if (focused) Color.White else Color(0x22FFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        download?.invoke()
    }
}

/** A dark, saturated colour from the poster for the page tint; null if it can't be loaded. */
private suspend fun posterTint(context: Context, url: String?): Color? {
    if (url == null) return null
    val result = context.imageLoader.execute(
        ImageRequest.Builder(context).data(url.replace("/t/p/w500/", "/t/p/w342/")).allowHardware(false).size(96).build(),
    )
    val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return null
    return withContext(Dispatchers.Default) {
        val p = Palette.from(bitmap).generate()
        val swatch = p.darkVibrantSwatch ?: p.vibrantSwatch ?: p.darkMutedSwatch ?: p.dominantSwatch ?: return@withContext null
        lerp(Color(swatch.rgb), Color.Black, 0.35f)
    }
}

/**
 * Opens the trailer in SmartTube if it's installed, else the YouTube app (TV, then phone), each asked
 * directly by package with a plain watch link, which both understand; any other YouTube handler last.
 * Before 145 this sent "vnd.youtube:" to whatever claimed it, which the TV apps can accept and then ignore.
 */
private fun openTrailer(context: Context, key: String) {
    val watch = Uri.parse("https://www.youtube.com/watch?v=$key")
    val preferred = listOf(
        "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv",
        "org.smarttube.stable", "org.smarttube.beta",
        "com.google.android.youtube.tv", "com.google.android.youtube",
    )
    val attempts = preferred.map { pkg -> Intent(Intent.ACTION_VIEW, watch).setPackage(pkg) } +
        Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$key")) + Intent(Intent.ACTION_VIEW, watch)
    for (intent in attempts) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.`package` != null && intent.resolveActivity(context.packageManager) == null) continue
        try {
            context.startActivity(intent)
            return
        } catch (e: ActivityNotFoundException) {
            android.util.Log.w("Marquee", "trailer: ${intent.`package` ?: intent.data} not available", e)
        } catch (e: SecurityException) {
            android.util.Log.w("Marquee", "trailer: ${intent.`package`} refused", e)
        }
    }
    android.widget.Toast.makeText(context, "No app here can play YouTube trailers. Install SmartTube or YouTube.", android.widget.Toast.LENGTH_LONG).show()
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    else -> "$bytes B"
}

/** Toggle this title in the user's collections, or start a new one. */
@Composable
private fun AddToCollectionDialog(vm: AppViewModel, titleId: String, state: UserState, onClose: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val mine = state.collections.filterKeys { !it.startsWith("tmdb:") }.filterValues { !it.deleted }.toList().sortedBy { it.second.name.lowercase() }
    // Film series from TMDB that you own at least one film of (e.g. Hellboy), so a film TMDB keeps
    // apart — a reboot, a spin-off — can join it. Its own series isn't offered.
    val library by vm.library.collectAsState()
    val own = (library.find(titleId) as? Movie)?.meta?.collectionId
    val series = remember(library) {
        library.movies.mapNotNull { m -> m.meta?.collectionId?.let { id -> id to ((m.meta?.collectionName ?: m.displayTitle).removeSuffix(" Collection").trim() + " Collection") } }
            .distinctBy { it.first }.filter { it.first != own }.sortedBy { it.second.lowercase() }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (naming) "New collection" else "Add to collection") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (naming) {
                    androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Star Trek") }, singleLine = true)
                } else {
                    Text("Your collections", fontWeight = FontWeight.Bold)
                    if (mine.isEmpty()) Text("You haven't made any yet.", color = TextDim)
                    mine.forEach { (id, c) ->
                        val inIt = titleId in c.titleIds
                        ActionButton((if (inIt) "✓  " else "+  ") + c.name + "  (${c.titleIds.size})", null, { vm.toggleInCollection(id, titleId) }, primary = inIt)
                    }
                    ActionButton("New collection…", null, { naming = true })
                    if (series.isNotEmpty()) {
                        Text("Film series", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                        Text("Add it to a series you already have, e.g. a reboot TMDB lists separately.", color = TextDim, fontSize = 12.sp)
                        series.forEach { (cid, cname) ->
                            val key = "tmdb:$cid"
                            val inIt = state.collections[key]?.let { !it.deleted && titleId in it.titleIds } == true
                            ActionButton((if (inIt) "✓  " else "+  ") + cname, null, { vm.toggleInCollection(key, titleId, cname) }, primary = inIt)
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                if (naming) {
                    if (name.isNotBlank()) vm.createCollection(name, titleId)
                    naming = false; name = ""
                } else onClose()
            }) { Text(if (naming) "Create" else "Done") }
        },
        dismissButton = if (naming) ({ androidx.compose.material3.TextButton(onClick = { naming = false }) { Text("Cancel") } }) else null,
    )
}

/** Aired episodes TMDB lists that aren't on the NAS, by season. */
@Composable
private fun MissingEpisodesDialog(vm: AppViewModel, show: Show, onClose: () -> Unit) {
    var result by remember(show.id) { mutableStateOf<Result<List<AppViewModel.MissingEpisode>>?>(null) }
    LaunchedEffect(show.id) { result = runCatching { vm.missingEpisodes(show) } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Missing episodes — ${show.displayTitle}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                val r = result
                when {
                    r == null -> Text("Checking TMDB…", color = TextDim)
                    r.isFailure -> Text("Couldn't check: ${r.exceptionOrNull()?.message}", color = Color(0xFFFF8A80))
                    r.getOrThrow().isEmpty() -> Text("You have every episode that has aired. Specials aren't counted.")
                    else -> {
                        val list = r.getOrThrow()
                        Text("${list.size} aired episode(s) aren't in your library. Specials aren't counted.", color = TextDim, fontSize = 13.sp)
                        list.groupBy { it.season }.forEach { (season, eps) ->
                            Text("Season $season (${eps.size})", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                            eps.forEach { e ->
                                Text("S%02dE%02d".format(e.season, e.episode) + (e.name?.let { " · $it" } ?: "") + (e.airDate?.let { "  ($it)" } ?: ""),
                                    color = Color(0xFFDDDDDD), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Close") } },
    )
}
