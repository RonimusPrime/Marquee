package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ronimus.marquee.data.HomeTab
import com.ronimus.marquee.data.Row as ShelfRow
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.data.ScanState
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.UserState

@Composable
fun HomeScreen(vm: AppViewModel, tab: HomeTab) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val scan by vm.scan.collectAsState()
    val settings by vm.settings.collectAsState()
    val rows = remember(library, state, tab) { Rows.build(library, state, tab) }
    val isTv = LocalIsTv.current
    var hero by remember(tab) { mutableStateOf<Title?>(null) }
    val heroTitle = hero ?: rows.firstOrNull()?.items?.firstOrNull()

    val open: (Title) -> Unit = { vm.navigate(Screen.Details(it.id)) }

    Box(Modifier.fillMaxSize().background(Surface)) {
        when {
            settings.sources.isEmpty() -> EmptyState(
                "Add your NAS to get started",
                "Marquee plays straight from your SMB shares. Add a Movies folder and a TV folder in Settings.",
                "Open Settings",
            ) { vm.navigate(Screen.Settings) }
            rows.isEmpty() && scan is ScanState.Scanning -> EmptyState("Scanning your library…", (scan as ScanState.Scanning).let { "${it.phase} — ${it.found} found" }, null) {}
            rows.isEmpty() -> EmptyState(
                if (tab == HomeTab.MY_LIST) "Your list is empty" else "Nothing here yet",
                if (tab == HomeTab.MY_LIST) "Add titles with \"My List\" on any details page." else "No videos were found in your sources. Check the folders in Settings, then rescan.",
                if (tab == HomeTab.MY_LIST) null else "Rescan",
            ) { vm.rescan() }
            isTv -> Row(Modifier.fillMaxSize()) {
                TvNavRail(vm, tab)
                Column(Modifier.fillMaxSize()) {
                    Hero(heroTitle, state, height = 300, onPlay = null)
                    ShelfList(rows, state, cardWidth = 130, onOpen = open, onFocused = { hero = it }, contentPadding = PaddingValues(bottom = 48.dp), requestInitialFocus = true)
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                PhoneTopBar(vm, tab)
                ShelfList(
                    rows, state, cardWidth = 110, onOpen = open, onFocused = null,
                    contentPadding = PaddingValues(bottom = 32.dp),
                    header = { Hero(heroTitle, state, height = 260, onPlay = { t -> vm.play(t) }, onInfo = open) },
                )
            }
        }
        if (scan is ScanState.Scanning && rows.isNotEmpty()) {
            val s = scan as ScanState.Scanning
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC000000)).padding(8.dp)) {
                Text("${s.phase} — ${s.found}", color = TextDim, fontSize = 12.sp)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp), color = Accent)
            }
        }
    }
}

@Composable
private fun ShelfList(
    rows: List<ShelfRow>,
    state: UserState,
    cardWidth: Int,
    onOpen: (Title) -> Unit,
    onFocused: ((Title) -> Unit)?,
    contentPadding: PaddingValues,
    requestInitialFocus: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    val first = remember { FocusRequester() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (header != null) item(key = "hero") { header() }
        rows.forEachIndexed { rowIndex, row ->
            item(key = "row-${row.title}") {
                Column {
                    Text(row.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(start = 24.dp, bottom = 8.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(row.items, key = { it.id }) { t ->
                            val isFirst = rowIndex == 0 && t === row.items.first()
                            PosterCard(
                                title = t,
                                width = cardWidth.dp,
                                progress = progressFor(t, state),
                                onClick = { onOpen(t) },
                                onFocused = onFocused?.let { f -> { f(t) } },
                                modifier = if (isFirst && requestInitialFocus) Modifier.focusRequester(first) else Modifier,
                            )
                        }
                    }
                }
            }
        }
    }
    if (requestInitialFocus) LaunchedEffect(rows.isNotEmpty()) { runCatching { first.requestFocus() } }
}

fun progressFor(t: Title, state: UserState): Float? = when (t) {
    is Movie -> state.progress[t.file.key]?.takeIf { it.inProgress }?.fraction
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

@Composable
private fun TvNavRail(vm: AppViewModel, tab: HomeTab) {
    Column(
        Modifier.fillMaxHeight().width(72.dp).background(Color(0xFF0B0B0B)).padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("M", color = Accent, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(12.dp))
        RailIcon(Icons.Filled.Search, "Search", false) { vm.navigate(Screen.Search) }
        RailIcon(Icons.Filled.Home, "Home", tab == HomeTab.HOME) { vm.setTab(HomeTab.HOME) }
        RailIcon(Icons.Filled.PlayArrow, "Movies", tab == HomeTab.MOVIES) { vm.setTab(HomeTab.MOVIES) }
        RailIcon(Icons.AutoMirrored.Filled.List, "Shows", tab == HomeTab.SHOWS) { vm.setTab(HomeTab.SHOWS) }
        RailIcon(Icons.Filled.Star, "My List", tab == HomeTab.MY_LIST) { vm.setTab(HomeTab.MY_LIST) }
        Spacer(Modifier.weight(1f))
        RailIcon(Icons.Filled.Refresh, "Rescan", false) { vm.rescan() }
        RailIcon(Icons.Filled.Settings, "Settings", false) { vm.navigate(Screen.Settings) }
    }
}

@Composable
private fun RailIcon(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(10.dp), focusScale = 1.1f) { focused ->
        Box(Modifier.size(48.dp).background(if (focused) Color.White else Color.Transparent), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = when {
                focused -> Color.Black
                selected -> Accent
                else -> TextDim
            })
        }
    }
}

@Composable
private fun PhoneTopBar(vm: AppViewModel, tab: HomeTab) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MARQUEE", color = Accent, fontSize = 22.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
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
