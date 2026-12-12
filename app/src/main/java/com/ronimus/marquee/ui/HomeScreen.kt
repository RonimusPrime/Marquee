@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ronimus.marquee.ui

import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.animateScrollBy
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.ronimus.marquee.data.HomeTab
import com.ronimus.marquee.data.SortOrder
import com.ronimus.marquee.data.ViewMode
import com.ronimus.marquee.data.WatchFilter
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.data.MovieCollection
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import com.ronimus.marquee.data.Row as ShelfRow
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.data.ScanState
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState

@Composable
fun HomeScreen(vm: AppViewModel, tab: HomeTab) {
    val homeCovered = LocalHomeCovered.current
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val settings by vm.settings.collectAsState()
    // Only whether a scan is running: reading the progress itself redrew all of Home on every tick.
    val scanning by remember { vm.scan.map { it is ScanState.Scanning }.distinctUntilChanged() }.collectAsState(false)
    val isTv = LocalIsTv.current
    var genre by remember(tab) { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf<String?>(null) }

    // Home is always rows; the library tabs follow the chosen view, genre and sort.
    val mode = if (tab == HomeTab.HOME) ViewMode.ROWS else settings.viewMode
    val sort = if (tab == HomeTab.HOME) SortOrder.ADDED else settings.sortOrder
    val pool = remember(library, state, tab) { vm.homeCached("pool", library, state, tab) { Rows.pool(library, state, tab) } }
    val genres = remember(pool) { vm.homeCached("genres", library, state, tab) { Rows.genres(pool) } }
    val watch = if (tab == HomeTab.HOME) WatchFilter.ALL else settings.watchFilter
    // Outside scores only matter to the score sorts, rows and rules; other views ignore their updates.
    val scoreMap by vm.scores.collectAsState()
    val scoreRowsShown = listOf(com.ronimus.marquee.data.HomeLayout.IMDB_TOP, com.ronimus.marquee.data.HomeLayout.CRITICS)
        .any { it in settings.homeOrder && it !in settings.homeHidden } ||
        settings.customRows.any { it.minImdb > 0 || it.minRotten > 0 || it.sort in com.ronimus.marquee.data.CustomRow.SCORE_SORTS }
    val usesScores = sort.needsScores || (tab == HomeTab.HOME && genre == null && watch == WatchFilter.ALL && scoreRowsShown)
    val scoreKey = if (usesScores) scoreMap else null
    val scores = remember(scoreKey) { vm.scoreLookup(scoreKey ?: emptyMap()) }
    val titles = remember(pool, genre, sort, watch, state, scoreKey) { vm.homeCached("titles", library, state, tab, genre, sort, watch, scoreKey) { Rows.filterSort(pool, genre, sort, watch, state, scores) } }
    val recs by vm.recommendations.collectAsState()
    val nextAirs by vm.nextAirs.collectAsState()
    val today = remember(nextAirs) { java.time.LocalDate.now().toString() }
    val builtRows = remember(library, state, tab, titles, genre, watch, settings.customRows, recs, scoreKey, nextAirs) { vm.homeCached("rows", library, state, tab, genre, sort, watch, settings.customRows, recs, scoreKey, nextAirs, today) {
        if (genre == null && watch == WatchFilter.ALL) Rows.build(library, state, tab, vm::hasUhdCopy, settings.customRows,
            if (tab == HomeTab.HOME) vm.becauseRows(library, state, recs) else emptyList(), scores, nextAirs, today)
        else {
            val ids = titles.map { it.id }.toSet()
            Rows.build(Library(library.movies.filter { it.id in ids }, library.shows.filter { it.id in ids }), state, tab)
        }
    } }
    // Phones and tablets: what's downloaded comes first on Home, so it's right there away from the NAS.
    val offline by vm.offlineItems.collectAsState()
    val rows = remember(builtRows, offline, library, tab, genre, watch, isTv) {
        val ids = offline.values.filter { it.done }.sortedByDescending { it.addedMs }.map { it.titleId }.distinct()
        val downloaded = ids.mapNotNull { library.find(it) }
        if (isTv || tab != HomeTab.HOME || genre != null || watch != WatchFilter.ALL || downloaded.isEmpty()) builtRows
        else listOf(com.ronimus.marquee.data.Row("Downloaded", downloaded)) + builtRows
    }
    // The hero follows focus only once it settles: updating it on every D-pad step redrew all of Home
    // and started a backdrop load per step, which is what made scrolling feel stiff. Only the hero
    // composables read heroState, so a change redraws just them.
    val heroState = remember(tab) { mutableStateOf<Title?>(null) }
    val pendingHero = remember(tab) { mutableStateOf<Title?>(null) }
    LaunchedEffect(tab) {
        androidx.compose.runtime.snapshotFlow { pendingHero.value }.collectLatest { t ->
            if (t != null) { kotlinx.coroutines.delay(160); heroState.value = t }
        }
    }

    val open: (Title) -> Unit = { vm.navigate(Screen.Details(it.id)) }
    val memory = vm.homeMemory("$tab|$mode|$genre|$watch")
    val collections = remember(library, state, tab, genre, watch, settings.collectionOrder) {
        if ((tab == HomeTab.HOME || tab == HomeTab.MOVIES) && genre == null && watch == WatchFilter.ALL)
            Rows.sortCollections(vm.homeCached("collections", library, state) { Rows.collections(library, state) }, settings.collectionOrder)
        else emptyList()
    }
    // Home follows the user's row order and hidden rows (Settings → Home rows); other tabs keep their own.
    val arranged = remember(rows, collections, tab, genre, watch, settings.homeOrder, settings.homeHidden) {
        if (tab != HomeTab.HOME || genre != null || watch != WatchFilter.ALL) null else {
            val natural = com.ronimus.marquee.data.HomeLayout.natural(rows.map { it.title }, collections.isNotEmpty())
            val names = com.ronimus.marquee.data.HomeLayout.arrange(
                natural, settings.homeOrder,
                com.ronimus.marquee.data.HomeLayout.effectiveHidden(natural, settings.homeOrder, settings.homeHidden),
            )
            val byName = rows.associateBy { it.title }
            val at = names.indexOf(com.ronimus.marquee.data.HomeLayout.COLLECTIONS)
            names.mapNotNull { byName[it] } to (if (at < 0) -1 else names.take(at).count { it in byName })
        }
    }
    val shownRows = arranged?.first ?: rows
    val collectionsBefore = arranged?.second
    val heroTitle = shownRows.firstOrNull()?.items?.firstOrNull()
    val openCollection: (MovieCollection) -> Unit = { vm.navigate(Screen.Collection(it.id)) }
    val cardWidth = if (isTv) 130 else 110

    @Composable
    fun Body() {
        Column(Modifier.fillMaxSize()) {
            val down by vm.nasDown.collectAsState()
            if (down.isNotEmpty()) NasDownBanner(down, hasDownloads = !isTv) { vm.recheckNas() }
            if (tab != HomeTab.HOME) {
                LibraryToolbar(
                    mode = mode, genre = genre, sort = sort, watch = watch, count = titles.size,
                    onView = { picker = "view" }, onGenre = { picker = "genre" }, onSort = { picker = "sort" }, onWatch = { picker = "watch" },
                    onSurprise = { picker = "surprise" },
                )
            }
            when {
                titles.isEmpty() && (genre != null || watch != WatchFilter.ALL) -> EmptyState("Nothing matches these filters", "Change the genre or watched filter.", "Show all") {
                    genre = null
                    vm.updateSettings { it.copy(watchFilter = WatchFilter.ALL) }
                }
                tab == HomeTab.MY_LIST && titles.isEmpty() -> EmptyState("Your list is empty", "Add titles with \"My List\" on any details page.", null) {}
                mode == ViewMode.GRID -> {
                val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(memory.listIndex, memory.listOffset)
                val restore = remember { FocusRequester() }
                DisposableEffect(gridState) { onDispose { memory.listIndex = gridState.firstVisibleItemIndex; memory.listOffset = gridState.firstVisibleItemScrollOffset } }
                LaunchedEffect(titles.isNotEmpty()) {
                    if (titles.any { it.id == memory.focusId }) { kotlinx.coroutines.delay(60); if (!homeCovered) runCatching { restore.requestFocus() } }
                }
                val jump = rememberAlphaJump(titles, sort, vm) { i -> gridState.scrollToItem(i) }
                Row(Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    GridCells.Adaptive(cardWidth.dp), Modifier.weight(1f).fillMaxHeight(), state = gridState,
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    gridItems(titles, key = { it.id }) { t ->
                        Column {
                            PosterCard(t, cardWidth.dp, progressFor(t, state), onClick = { open(t) }, watched = isWatched(t, state),
                                onFocused = { memory.focusId = t.id },
                                modifier = when (t.id) {
                                    jump.targetId -> Modifier.focusRequester(jump.focus)
                                    memory.focusId -> Modifier.focusRequester(restore)
                                    else -> Modifier
                                })
                            Text(t.displayTitle, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                            t.displayYear?.let { Text(it.toString(), color = TextDim, fontSize = 11.sp) }
                        }
                    }
                }
                AlphaJumpBar(jump, if (sort == SortOrder.TITLE) titles.getOrNull(gridState.firstVisibleItemIndex)?.let { com.ronimus.marquee.data.AlphaIndex.letterOf(it.displayTitle) } else null)
                }
                }
                mode == ViewMode.LIST -> {
                val listModeState = androidx.compose.foundation.lazy.rememberLazyListState(memory.listIndex, memory.listOffset)
                DisposableEffect(listModeState) { onDispose { memory.listIndex = listModeState.firstVisibleItemIndex; memory.listOffset = listModeState.firstVisibleItemScrollOffset } }
                val jump = rememberAlphaJump(titles, sort, vm) { i -> listModeState.scrollToItem(i) }
                Row(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight(), state = listModeState,
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(titles, key = { it.id }) { t ->
                        Box(if (t.id == jump.targetId) Modifier.focusRequester(jump.focus) else Modifier) { TitleListRow(t, progressFor(t, state), isTv) { open(t) } }
                    }
                }
                AlphaJumpBar(jump, if (sort == SortOrder.TITLE) titles.getOrNull(listModeState.firstVisibleItemIndex)?.let { com.ronimus.marquee.data.AlphaIndex.letterOf(it.displayTitle) } else null)
                }
                }
                isTv -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Size everything from the real screen: the hero takes the top ~45% and a full
                    // row of posters (plus room for the focus zoom) must fit below it, on any TV.
                    val heroH = if (tab == HomeTab.HOME) maxHeight * 0.45f else 0.dp
                    val cardH = ((maxHeight - heroH) * 0.62f).coerceIn(140.dp, 320.dp)
                    val tvCard = (cardH.value / 1.5f).toInt()
                    if (tab == HomeTab.HOME) TvHeroBackdrop(vm, heroState, heroTitle)
                    Column(Modifier.fillMaxSize()) {
                        if (tab == HomeTab.HOME) TvHeroText(vm, heroState, heroTitle, state, heroH)
                        ShelfList(shownRows, state, memory, cardWidth = tvCard, onOpen = open, onFocused = { pendingHero.value = it },
                            contentPadding = PaddingValues(bottom = TV_SAFE_V), requestInitialFocus = true,
                            collections = collections, onOpenCollection = openCollection, collectionsBefore = collectionsBefore)
                    }
                }
                else -> ShelfList(
                    shownRows, state, memory, cardWidth = cardWidth, onOpen = open, onFocused = null,
                    collections = collections, onOpenCollection = openCollection, collectionsBefore = collectionsBefore,
                    contentPadding = PaddingValues(bottom = 32.dp),
                    header = if (tab == HomeTab.HOME) ({ Hero(heroTitle, state, height = 260, onPlay = { t -> vm.play(t) }, onInfo = open) }) else null,
                )
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Surface)) {
        when {
            settings.sources.isEmpty() -> EmptyState(
                "Add your NAS to get started",
                "Marquee plays straight from your SMB shares. Add a Movies folder and a TV folder in Settings.",
                "Open Settings",
            ) { vm.navigate(Screen.Settings) }
            pool.isEmpty() && scanning -> EmptyState("Scanning your library…", "Titles appear here as they're found.", null) {}
            pool.isEmpty() && tab != HomeTab.MY_LIST -> EmptyState(
                "Nothing here yet",
                "No videos were found in your sources. Check the folders in Settings, then rescan.",
                "Rescan",
            ) { vm.rescan() }
            isTv -> Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().padding(start = RAIL_COLLAPSED)) { Body() }
                TvNavRail(vm, tab)
            }
            else -> Column(Modifier.fillMaxSize()) {
                PhoneTopBar(vm, tab)
                Body()
            }
        }
    }

    when (picker) {
        "view" -> ChoiceDialog("View", ViewMode.entries, mode, { it.label }) { v ->
            if (v != null) vm.updateSettings { it.copy(viewMode = v) }; picker = null
        }
        "watch" -> ChoiceDialog("Show", WatchFilter.entries, watch, { it.label }) { v ->
            if (v != null) vm.updateSettings { it.copy(watchFilter = v) }; picker = null
        }
        "surprise" -> SurpriseDialog(vm, titles) { picker = null }
        "sort" -> ChoiceDialog("Sort by", SortOrder.entries.filter { !it.needsScores || vm.hasOmdbKey }, sort, { it.label }) { v ->
            if (v != null) vm.updateSettings { it.copy(sortOrder = v) }; picker = null
        }
        "genre" -> ChoiceDialog("Genre", listOf("") + genres, genre ?: "", { it.ifEmpty { "All genres" } }) { v ->
            if (v != null) genre = v.ifEmpty { null }; picker = null
        }
    }
}

@Composable
private fun CollectionsShelf(
    collections: List<MovieCollection>, cardWidth: Int, onOpen: (MovieCollection) -> Unit,
    memory: AppViewModel.HomeMemory? = null, restore: FocusRequester? = null,
) {
    Column {
        Text("Collections", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(start = 24.dp, bottom = 8.dp))
        // Like the other rows: keeps its scroll and the focused card, so Back from a collection lands on it.
        val saved = memory?.rowScroll?.get(COLLECTIONS_ROW)
        val rowState = androidx.compose.foundation.lazy.rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
        if (memory != null) DisposableEffect(rowState) { onDispose { memory.rowScroll[COLLECTIONS_ROW] = rowState.firstVisibleItemIndex to rowState.firstVisibleItemScrollOffset } }
        LazyRow(state = rowState, contentPadding = PaddingValues(start = 24.dp, end = 48.dp, top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(collections, key = { it.id }) { c ->
                val isRestore = memory != null && restore != null && memory.focusRow == COLLECTIONS_ROW && memory.focusId == c.id
                CollectionCard(c, cardWidth,
                    modifier = if (isRestore) Modifier.focusRequester(restore!!) else Modifier,
                    onFocused = { memory?.let { it.focusRow = COLLECTIONS_ROW; it.focusId = c.id } },
                ) { onOpen(c) }
            }
        }
    }
}

/** True while Home is kept alive underneath another screen: it must not grab focus then. */
val LocalHomeCovered = androidx.compose.runtime.staticCompositionLocalOf { false }

/** State for the A–Z bar beside a grid or list: the letters, and which item to focus after a jump. */
class AlphaJump(val letters: List<Char>, val onJump: (Char) -> Unit, val focus: FocusRequester, val targetId: String?)

/**
 * Letters come from an A–Z ordering of [titles] so the bar works whatever the sort; picking a letter
 * switches the sort to A–Z first if needed, then scrolls there and focuses the first title with it.
 */
@Composable
fun rememberAlphaJump(titles: List<Title>, sort: SortOrder, vm: AppViewModel, scrollTo: suspend (Int) -> Unit): AlphaJump {
    val letters = remember(titles) { com.ronimus.marquee.data.AlphaIndex.starts(Rows.filterSort(titles, null, SortOrder.TITLE)).map { it.first }.sorted() }
    var pending by remember { mutableStateOf<Char?>(null) }
    var targetId by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(pending, titles, sort) {
        val letter = pending ?: return@LaunchedEffect
        if (sort != SortOrder.TITLE) return@LaunchedEffect // wait for the switch to A–Z to land
        val i = com.ronimus.marquee.data.AlphaIndex.starts(titles).firstOrNull { it.first == letter }?.second
        pending = null
        if (i != null) {
            targetId = titles[i].id
            scrollTo(i)
            kotlinx.coroutines.delay(60)
            runCatching { focus.requestFocus() }
        }
    }
    return AlphaJump(letters, { letter ->
        if (sort != SortOrder.TITLE) vm.updateSettings { it.copy(sortOrder = SortOrder.TITLE) }
        pending = letter
    }, focus, targetId)
}

/** Narrow column of letters at the right edge; hidden for short lists. */
@Composable
fun AlphaJumpBar(jump: AlphaJump, current: Char?) {
    if (jump.letters.size < 4) return
    BoxWithConstraints(Modifier.fillMaxHeight().width(34.dp).padding(vertical = 8.dp)) {
    // Fit every letter in the height available (27 of them on a 1080p TV under the toolbar).
    val rowH = (maxHeight / jump.letters.size).coerceIn(12.dp, 24.dp)
    val font = (rowH.value * 0.62f).coerceIn(9f, 13f).sp
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        jump.letters.forEach { letter ->
            Focusable(onClick = { jump.onJump(letter) }, shape = RoundedCornerShape(50), focusScale = 1.25f) { focused ->
                Box(
                    Modifier.size(width = 28.dp, height = rowH).background(if (focused) Color.White else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        letter.toString(), fontSize = font, fontWeight = FontWeight.Bold,
                        color = when { focused -> Color.Black; letter == current -> Accent; else -> TextDim },
                    )
                }
            }
        }
    }
    }
}

/** Up to four posters as a 2×2 grid; gaps stay dark. */
@Composable
fun CollectionMosaic(posters: List<String>, modifier: Modifier = Modifier) {
    Column(modifier) {
        for (r in 0 until 2) Row(Modifier.weight(1f).fillMaxWidth()) {
            for (col in 0 until 2) Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF1C1C1C))) {
                posters.getOrNull(r * 2 + col)?.let {
                    AsyncImage(com.ronimus.marquee.ArtworkWarmer.cardUrl(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** HomeMemory's row name for the Collections shelf. */
private const val COLLECTIONS_ROW = "\u0000collections"

@Composable
fun CollectionCard(c: MovieCollection, cardWidth: Int, modifier: Modifier = Modifier, onFocused: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(modifier.width(cardWidth.dp)) {
        Focusable(onClick = onClick, onFocused = onFocused, modifier = Modifier.width(cardWidth.dp).height((cardWidth * 1.5f).dp)) {
            Box(Modifier.fillMaxSize().background(SurfaceRaised)) {
                Text(c.name, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center).padding(8.dp), maxLines = 4)
                if (c.isMosaic) {
                    CollectionMosaic(c.mosaic, Modifier.fillMaxSize())
                    // A mosaic has no title of its own: name it in a fade along the bottom, under the lower posters only.
                    Column(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000)), startY = 0f))
                            .padding(start = 8.dp, end = 8.dp, top = 22.dp, bottom = 7.dp),
                    ) {
                        Text(c.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
                        Text(c.countLabel, color = Color(0xFFD0D0D0), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    c.poster?.let { AsyncImage(com.ronimus.marquee.ArtworkWarmer.cardUrl(it), c.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    Text(
                        c.countLabel, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryToolbar(
    mode: ViewMode, genre: String?, sort: SortOrder, watch: WatchFilter, count: Int,
    onView: () -> Unit, onGenre: () -> Unit, onSort: () -> Unit, onWatch: () -> Unit,
    onSurprise: () -> Unit = {},
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item { ToolbarChip("View: ${mode.label}", onView) }
        item { ToolbarChip("Genre: ${genre ?: "All"}", onGenre) }
        item { ToolbarChip("Sort: ${sort.label}", onSort) }
        item { ToolbarChip("Show: ${watch.label}", onWatch) }
        item { ToolbarChip("Surprise me", onSurprise) }
        item { Text("$count titles", color = TextDim, fontSize = 13.sp) }
    }
}

@Composable
private fun ToolbarChip(label: String, onClick: () -> Unit) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(18.dp), focusScale = 1.05f) { focused ->
        Text(
            label, color = if (focused) Color.Black else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.background(if (focused) Color.White else Color(0x33FFFFFF)).padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun TitleListRow(t: Title, progress: Float?, isTv: Boolean, onClick: () -> Unit) {
    Focusable(onClick = onClick, focusScale = 1.01f, modifier = Modifier.fillMaxWidth()) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else SurfaceRaised).padding(10.dp)) {
            Box(Modifier.width(if (isTv) 80.dp else 64.dp).height(if (isTv) 120.dp else 96.dp).background(Color.DarkGray)) {
                t.posterUrl?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomStart))
            }
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Text(t.displayTitle, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    t.subtitleLine() + if (t is Show) "   ${t.seasons.size} season(s) · ${t.episodes.size} episodes" else "",
                    color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp),
                )
                t.meta?.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = Color(0xFFDDDDDD), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun ShelfList(
    rows: List<ShelfRow>,
    state: UserState,
    memory: AppViewModel.HomeMemory,
    cardWidth: Int,
    onOpen: (Title) -> Unit,
    onFocused: ((Title) -> Unit)?,
    contentPadding: PaddingValues,
    requestInitialFocus: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    collections: List<MovieCollection> = emptyList(),
    onOpenCollection: (MovieCollection) -> Unit = {},
    /** Row index the Collections shelf goes before; -1 hides it; null = after Recently Added. */
    collectionsBefore: Int? = null,
) {
    val first = remember { FocusRequester() }
    val restore = remember { FocusRequester() }
    // Back from a film's page lands where you were: same scroll, same poster.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(memory.listIndex, memory.listOffset)
    DisposableEffect(listState) { onDispose { memory.listIndex = listState.firstVisibleItemIndex; memory.listOffset = listState.firstVisibleItemScrollOffset } }
    val isTv = LocalIsTv.current
    // TV: the list never scrolls itself to follow focus (zero BringIntoViewSpec). Instead, when a row
    // gains focus it is scrolled so its top sits exactly at the top of the list area, so the row above
    // is entirely out of view whatever its height. Rows keep a horizontal pivot of their own.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pivotPx = with(density) { 44.dp.toPx() }
    val rowSpec = remember(pivotPx) {
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> get() = Glide
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - pivotPx
        }
    }
    val columnSpec = remember {
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val defaultSpec = androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current
    @Composable
    fun Snap(index: Int, content: @Composable () -> Unit) {
        if (!isTv) { content(); return }
        Box(Modifier.onFocusChanged {
            if (it.hasFocus) scope.launch {
                // Glide to the row when it's on screen; jump only when it isn't laid out yet.
                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { v -> v.index == index }
                if (info != null) listState.animateScrollBy(info.offset.toFloat(), Glide) else listState.animateScrollToItem(index)
            }
        }) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides rowSpec) { content() }
        }
    }
    // By default Collections sit after the personal rows (Continue Watching / My List) and Recently Added.
    val collectionsAt = collectionsBefore ?: (rows.indexOfFirst { it.title == "Recently Added" }.coerceAtLeast(0) + 1)
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides (if (isTv) columnSpec else defaultSpec),
    ) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        var index = 0
        if (header != null) { item(key = "hero") { header() }; index++ }
        rows.forEachIndexed { rowIndex, row ->
            if (rowIndex == collectionsAt && collections.isNotEmpty()) {
                val i = index++
                item(key = "collections") { Snap(i) { CollectionsShelf(collections, cardWidth, onOpenCollection, memory, restore) } }
            }
            val i = index++
            item(key = "row-${row.title}") { Snap(i) {
                Column {
                    Text(row.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(start = 24.dp, bottom = 8.dp))
                    val saved = memory.rowScroll[row.title]
                    val rowState = androidx.compose.foundation.lazy.rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
                    DisposableEffect(rowState) { onDispose { memory.rowScroll[row.title] = rowState.firstVisibleItemIndex to rowState.firstVisibleItemScrollOffset } }
                    LazyRow(state = rowState, contentPadding = PaddingValues(start = 24.dp, end = 48.dp, top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(row.items, key = { it.id }) { t ->
                            val isFirst = rowIndex == 0 && t === row.items.first()
                            val isRestore = row.title == memory.focusRow && t.id == memory.focusId
                            PosterCard(
                                title = t,
                                width = cardWidth.dp,
                                progress = progressFor(t, state),
                                watched = isWatched(t, state),
                                onClick = { onOpen(t) },
                                onFocused = {
                                    memory.focusRow = row.title; memory.focusId = t.id
                                    onFocused?.invoke(t)
                                },
                                modifier = Modifier
                                    .then(if (isFirst && requestInitialFocus) Modifier.focusRequester(first) else Modifier)
                                    .then(if (isRestore) Modifier.focusRequester(restore) else Modifier),
                            )
                        }
                    }
                }
            } }
        }
        if (collectionsAt == rows.size && collections.isNotEmpty()) {
            val i = index++
            item(key = "collections") { Snap(i) { CollectionsShelf(collections, cardWidth, onOpenCollection, memory, restore) } }
        }
        // Room below the last rows so they too can scroll up to the top of the list area.
        if (isTv) item(key = "tail") { Spacer(Modifier.fillParentMaxHeight(0.6f)) }
    }
    }
    val homeCovered = LocalHomeCovered.current
    if (requestInitialFocus && !homeCovered) LaunchedEffect(rows.isNotEmpty()) {
        val canRestore = rows.any { r -> r.title == memory.focusRow && r.items.any { it.id == memory.focusId } } ||
            (memory.focusRow == COLLECTIONS_ROW && collections.any { it.id == memory.focusId })
        if (canRestore) {
            kotlinx.coroutines.delay(60) // let the restored scroll positions lay the poster out
            if (runCatching { restore.requestFocus() }.isSuccess) return@LaunchedEffect
        }
        if (runCatching { first.requestFocus() }.isFailure) {
            // The first row isn't laid out (list restored further down): go back to the top.
            listState.scrollToItem(0)
            kotlinx.coroutines.delay(60)
            runCatching { first.requestFocus() }
        }
    }
}

fun isWatched(t: Title, state: UserState): Boolean = Rows.watched(t, state)

fun progressFor(t: Title, state: UserState): Float? = when (t) {
    is Movie -> Rows.latestMovieProgress(t, state)?.second?.takeIf { it.inProgress }?.fraction
    is Show -> Rows.nextUp(t, state).let { state.progress[it.file.key]?.takeIf { p -> p.inProgress }?.fraction }
}

@Composable
private fun Hero(title: Title?, state: UserState, height: Int, onPlay: ((Title) -> Unit)?, onInfo: ((Title) -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().height(height.dp)) {
        if (title == null) return@Box
        val image = title.backdropUrl
        if (image != null) AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(heroSideGradient))
        Box(Modifier.fillMaxSize().background(heroGradient))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 16.dp, end = 24.dp).fillMaxWidth(0.6f)) {
            Text(title.displayTitle, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(title.subtitleLine(), color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            if (title is Show) {
                val next = Rows.nextUp(title, state)
                Text("Next: ${next.code}" + (next.name?.let { " · $it" } ?: ""), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
            title.meta?.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Color.White, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
            if (onPlay != null) {
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Play", Icons.Filled.PlayArrow, { onPlay(title) }, primary = true)
                    if (onInfo != null) ActionButton("Info", Icons.Filled.Info, { onInfo(title) })
                }
            }
        }
    }
}

/** Collapsed rail width; the home content is inset by this so the expanded rail overlays instead of reflowing it. */
private val RAIL_COLLAPSED = 80.dp
private val RAIL_EXPANDED = 184.dp

@Composable
private fun TvNavRail(vm: AppViewModel, tab: HomeTab) {
    // Google TV style: icons only until focus enters the rail, then it widens over the content with labels.
    val settings by vm.settings.collectAsState()
    var focusInside by remember { mutableStateOf(false) }
    // Widen only once focus has stayed in the rail a moment: coming back to Home, focus can pass through the
    // rail on its way to the poster it's restored to, and widening for that made the rail jump (build 147).
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(focusInside) {
        if (focusInside) { kotlinx.coroutines.delay(180); settled = true } else settled = false
    }
    val expanded = focusInside && settled && settings.railLabels
    val width by androidx.compose.animation.core.animateDpAsState(if (expanded) RAIL_EXPANDED else RAIL_COLLAPSED, label = "rail")
    BoxWithConstraints(
        Modifier.fillMaxHeight().width(width)
            .background(Brush.horizontalGradient(listOf(Color(0xFF0B0B0B), Color(0xF20B0B0B))))
            .onFocusChanged { focusInside = it.hasFocus },
    ) {
        // Size rows from the real height so all of them fit on any TV; scrolling is only a backstop.
        val rows = 9
        val fixed = TV_SAFE_V * 2 + 44.dp
        val gap = 8.dp
        val size = ((maxHeight - fixed - gap * (rows + 1)) / rows).coerceIn(36.dp, 46.dp)
        Column(
            Modifier.fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(top = TV_SAFE_V, bottom = TV_SAFE_V, start = 16.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(Modifier.height(44.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("M", color = Accent, fontSize = 28.sp, fontWeight = FontWeight.Black)
                if (expanded) Text("ARQUEE", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
            }
            RailRow(null, settings.currentProfile.name, false, size, expanded, avatar = { ProfileAvatar(settings.currentProfile, 30.dp) }) { vm.openProfilePicker() }
            RailRow(RailIcons.search, "Search", false, size, expanded) { vm.navigate(Screen.Search) }
            RailRow(RailIcons.home, "Home", tab == HomeTab.HOME, size, expanded) { vm.setTab(HomeTab.HOME) }
            RailRow(RailIcons.movies, "Movies", tab == HomeTab.MOVIES, size, expanded) { vm.setTab(HomeTab.MOVIES) }
            RailRow(RailIcons.shows, "Shows", tab == HomeTab.SHOWS, size, expanded) { vm.setTab(HomeTab.SHOWS) }
            RailRow(RailIcons.myList, "My List", tab == HomeTab.MY_LIST, size, expanded) { vm.setTab(HomeTab.MY_LIST) }
            Spacer(Modifier.height(gap))
            RailRow(RailIcons.surprise, "Surprise me", false, size, expanded) { vm.surpriseMe() }
            RailRow(RailIcons.rescan, "Rescan", false, size, expanded) { vm.rescan() }
            RailRow(RailIcons.settings, "Settings", false, size, expanded) { vm.navigate(Screen.Settings) }
        }
    }
}

@Composable
private fun RailRow(
    icon: ImageVector?,
    label: String,
    selected: Boolean,
    size: androidx.compose.ui.unit.Dp,
    expanded: Boolean,
    avatar: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val pill = RoundedCornerShape(50)
    Focusable(onClick = onClick, shape = pill, focusScale = 1f, modifier = if (expanded) Modifier.fillMaxWidth() else Modifier) { focused ->
        val tint = when {
            focused -> Color.Black
            selected -> Accent
            else -> TextDim
        }
        Row(
            (if (expanded) Modifier.fillMaxWidth() else Modifier).height(size)
                .background(if (focused) Color.White else Color.Transparent, pill)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                if (avatar != null) avatar() else Icon(icon!!, contentDescription = label, tint = tint, modifier = Modifier.size(26.dp))
            }
            if (expanded) {
                Spacer(Modifier.width(10.dp))
                Text(
                    label, color = if (focused) Color.Black else if (selected) Accent else Color(0xFFE6E6E6),
                    fontSize = 14.sp, fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
    }
}

/** Outline icon set for the TV rail (design E); 24x24 strokes, drawn to take the caller's tint. */
private object RailIcons {
    private fun outline(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes(),
        fill = null,
        stroke = androidx.compose.ui.graphics.SolidColor(Color.White),
        strokeLineWidth = 1.8f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
        strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
    ).build()

    val search by lazy { outline("Search", "M18 11a7 7 0 1 1-14 0a7 7 0 1 1 14 0M20.5 20.5l-4.6-4.6") }
    val home by lazy { outline("Home", "M3.5 10.5L12 3.5l8.5 7M5.5 9v11.5h4.5v-6h4v6h4.5V9") }
    val movies by lazy { outline("Movies", "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM7.5 4v16M16.5 4v16M3 9h4.5M3 15h4.5M16.5 9H21M16.5 15H21") }
    val shows by lazy { outline("Shows", "M5 6.5h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2zM8.5 2.5l3.5 4 3.5-4M9 22h6") }
    val myList by lazy { outline("MyList", "M6.5 3.5h11a1 1 0 0 1 1 1V21l-6.5-4.5L5.5 21V4.5a1 1 0 0 1 1-1z") }
    val surprise by lazy { outline("Surprise", "M3 7h3.5c4.5 0 6.5 10 11 10H21M18 14l3 3-3 3M3 17h3.5c1.7 0 3-1.4 4-3.2M13.5 10.2C14.5 8.4 15.8 7 17.5 7H21M18 4l3 3-3 3") }
    val rescan by lazy { outline("Rescan", "M20 12a8 8 0 1 1-2.4-5.7M20.5 4v5h-5") }
    val settings by lazy { outline("Settings", "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0M12 2.8v2.4M12 18.8v2.4M2.8 12h2.4M18.8 12h2.4M5.5 5.5l1.7 1.7M16.8 16.8l1.7 1.7M5.5 18.5l1.7-1.7M16.8 7.2l1.7-1.7M18 12a6 6 0 1 1-12 0a6 6 0 1 1 12 0") }
}

@Composable
private fun PhoneTopBar(vm: AppViewModel, tab: HomeTab) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MARQUEE", color = Accent, fontSize = 22.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            val settings by vm.settings.collectAsState()
            Focusable(onClick = { vm.openProfilePicker() }, shape = RoundedCornerShape(8.dp)) {
                ProfileAvatar(settings.currentProfile, 32.dp, Modifier.padding(4.dp))
            }
            Focusable(onClick = { vm.surpriseMe() }) { Icon(ShuffleIcon, "Surprise me", tint = Color.White, modifier = Modifier.padding(8.dp)) }
            Focusable(onClick = { vm.navigate(Screen.Search) }) { Icon(Icons.Filled.Search, "Search", tint = Color.White, modifier = Modifier.padding(8.dp)) }
            Focusable(onClick = { vm.navigate(Screen.Settings) }) { Icon(Icons.Filled.Settings, "Settings", tint = Color.White, modifier = Modifier.padding(8.dp)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            listOf(HomeTab.HOME to "Home", HomeTab.MOVIES to "Movies", HomeTab.SHOWS to "Shows", HomeTab.MY_LIST to "My List").forEach { (t, label) ->
                Focusable(onClick = { vm.setTab(t) }, shape = RoundedCornerShape(16.dp)) {
                    Text(
                        label, color = if (t == tab) Color.Black else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.background(if (t == tab) Color.White else Color(0x33FFFFFF)).padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyState(title: String, body: String, action: String?, onAction: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(body, color = TextDim, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
        if (action != null) {
            ActionButton(action, null, onAction, primary = true, modifier = Modifier.focusRequester(focus))
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        }
    }
}

/** Android TV overscan-safe margins: many TVs crop the outer few percent of the picture. */
val TV_SAFE_V = 27.dp
val TV_SAFE_H = 48.dp

/** Full-bleed backdrop for the TV hero, anchored to the top so faces aren't cut off. */
@Composable
private fun BoxWithConstraintsScope.TvHeroBackdrop(vm: AppViewModel, heroState: androidx.compose.runtime.State<Title?>, fallback: Title?) {
    val settings by vm.settings.collectAsState()
    val image = com.ronimus.marquee.data.TmdbImages.backdrop((heroState.value ?: fallback)?.backdropUrl, LocalIsTv.current) ?: return
    // Clipped: the drift scales the picture past its box, and without the clip its bottom edge showed as a
    // stripe across the poster row below the fade (build 143).
    Box(Modifier.fillMaxWidth().height(maxHeight * 0.72f).clipToBounds()) {
        // A slow drift (6% zoom and a small pan over 40 s, back and forth) keeps the banner alive without
        // distracting; stopped while Home is covered by another screen or when turned off in Settings.
        val moving = settings.movingBanner && !LocalHomeCovered.current
        val drift = if (moving) {
            val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "drift")
            t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(40_000, easing = androidx.compose.animation.core.LinearEasing),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ), label = "driftValue")
        } else null
        androidx.compose.animation.Crossfade(image, animationSpec = androidx.compose.animation.core.tween(450), label = "heroBackdrop") { img ->
            AsyncImage(img, null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize().graphicsLayer {
                val p = drift?.value ?: 0f
                val scale = 1f + 0.06f * p
                scaleX = scale; scaleY = scale
                translationX = -size.width * 0.015f * p
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.7f, 0.3f)
            })
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Surface, 0.45f to Surface.copy(alpha = 0.55f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Surface)))
    }
}

@Composable
private fun TvHeroText(vm: AppViewModel, heroState: androidx.compose.runtime.State<Title?>, fallback: Title?, state: UserState, height: androidx.compose.ui.unit.Dp) {
    val current = heroState.value ?: fallback
    androidx.compose.animation.AnimatedContent(
        current, label = "heroText",
        transitionSpec = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) },
        contentKey = { it?.id },
    ) { title -> TvHeroTextContent(vm, title, state, height) }
}

@Composable
private fun TvHeroTextContent(vm: AppViewModel, title: Title?, state: UserState, height: androidx.compose.ui.unit.Dp) {
    Box(Modifier.fillMaxWidth().height(height).padding(start = 24.dp, end = TV_SAFE_H, top = TV_SAFE_V, bottom = 4.dp)) {
        if (title == null) return@Box
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.55f)) {
            TitleLogo(vm, title, maxWidth = 360.dp, maxHeight = 96.dp) {
                Text(title.displayTitle, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(title.subtitleLine(), color = Color(0xFFDDDDDD), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            if (title is Show) {
                val next = Rows.nextUp(title, state)
                Text("Next: ${next.code}" + (next.name?.let { " · $it" } ?: ""), color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
            }
            title.meta?.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Color.White, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}


/** Shown while the NAS doesn't answer: why films won't play, and a way to check again. */
@Composable
private fun NasDownBanner(hosts: List<String>, hasDownloads: Boolean, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).background(Color(0xFF5A1A1A), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Can't reach your NAS (${hosts.joinToString()})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(
                "It may be asleep, off, or this device is off the home network. Films on it won't play until it's back" +
                    (if (hasDownloads) "; downloaded ones still will." else ". Checking again every few seconds."),
                color = Color(0xFFEEDDDD), fontSize = 12.sp,
            )
        }
        Focusable(onClick = onRetry, shape = RoundedCornerShape(16.dp), focusScale = 1.05f) { focused ->
            Text("Check now", color = if (focused) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.background(if (focused) Color.White else Color(0x33FFFFFF)).padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}
