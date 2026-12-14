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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.data.LibrarySearch

@Composable
fun SearchScreen(vm: AppViewModel) {
    val library by vm.library.collectAsState()
    val state by vm.userState.collectAsState()
    val query by vm.searchQuery.collectAsState()
    var kind by rememberSaveable { mutableStateOf("All") }
    var quality by rememberSaveable { mutableStateOf("Any") }
    var watch by rememberSaveable { mutableStateOf("All") }
    var genre by rememberSaveable { mutableStateOf("Any") }
    var filtersOpen by remember { mutableStateOf(false) }
    val filters = com.ronimus.marquee.data.SmartSearch.Filters(kind, quality, watch, genre)
    val active = filters.active
    val revision by vm.qualityRevision.collectAsState()
    val genres = remember(library) { library.titles.flatMap { it.meta?.genres.orEmpty() }.distinct().sorted() }
    val emptyGroups = remember { LibrarySearch.Grouped(emptyList(), emptyList(), emptyList(), emptyList()) }
    val completedGroups by produceState<Pair<List<Any?>, LibrarySearch.Grouped>?>(null, library, query, state, filters, revision) {
        val requestKey = listOf(library, query, state, filters, revision)
        val foundGroups = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val visible = library.titles.filterNot { state.isHidden(it.id) }
            val eligible = com.ronimus.marquee.data.SmartSearch.apply(visible, state, filters, vm::knownHeight)
            if (active && query.isBlank()) {
                val sorted = eligible.sortedBy { it.displayTitle.lowercase() }
                LibrarySearch.Grouped(sorted.filterIsInstance<com.ronimus.marquee.model.Movie>(), sorted.filterIsInstance<com.ronimus.marquee.model.Show>(), emptyList(), emptyList())
            } else {
                val found = LibrarySearch.grouped(eligible, if (active || query.isBlank()) emptyList() else com.ronimus.marquee.data.Rows.collections(library, state), query, includePeople = !active)
                if (active) found.copy(collections = emptyList(), people = emptyList()) else found
            }
        }
        value = requestKey to foundGroups
    }
    val currentKey = listOf(library, query, state, filters, revision)
    val searching = completedGroups?.first != currentKey
    val groups = if (searching) emptyGroups else completedGroups?.second ?: emptyGroups
    val results = remember(groups) { groups.movies + groups.shows }
    val isTv = LocalIsTv.current
    // TMDB titles that aren't on the NAS, so they can go on the Wanted list. Asked once typing pauses.
    var outside by remember(query, active) { mutableStateOf<List<Pair<com.ronimus.marquee.data.Tmdb.Candidate, Boolean>>>(emptyList()) }
    LaunchedEffect(query, active) {
        outside = emptyList()
        if (active || query.trim().length < 3) return@LaunchedEffect
        kotlinx.coroutines.delay(800)
        outside = vm.searchOutside(query.trim())
    }
    val card = if (isTv) 130.dp else 105.dp
    // Back from a result returns to that result, not the keyboard. The memory is per query.
    val searchMemory = vm.homeMemory("search:${query.trim().lowercase()}:$filters")
    val searchGrid = rememberRestoringGrid(searchMemory)
    val searchRestore = remember { FocusRequester() }
    var restoredOnce by remember { mutableStateOf(false) }
    LaunchedEffect(results.isNotEmpty()) {
        if (!restoredOnce && results.any { it.id == searchMemory.focusId }) {
            kotlinx.coroutines.delay(80)
            if (runCatching { searchRestore.requestFocus() }.isSuccess) restoredOnce = true
        }
    }

    val grid: @Composable (Modifier) -> Unit = { mod ->
        val recent by vm.recentSearches.collectAsState()
        if (!active && query.isBlank() && recent.isNotEmpty()) {
            androidx.compose.foundation.lazy.LazyColumn(mod, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent searches", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = { vm.clearRecentSearches() }) { Text("Clear") }
                    }
                }
                items(recent.size) { i ->
                    val q = recent[i]
                    Focusable(onClick = { vm.searchQuery.value = q }, focusScale = 1.02f, shape = RoundedCornerShape(6.dp)) { focused ->
                        Text(q, color = if (focused) Color.Black else Color.White, fontSize = 16.sp,
                            modifier = Modifier.background(if (focused) Color.White else SurfaceRaised).padding(horizontal = 16.dp, vertical = 10.dp))
                    }
                }
            }
        } else if (searching) {
            Box(mod, contentAlignment = Alignment.Center) { Text("Searching library…", color = TextDim) }
        } else if ((active || query.isNotBlank()) && groups.isEmpty && outside.isEmpty()) {
            Box(mod, contentAlignment = Alignment.Center) { Text(if (active) "No titles match the current filters" else "No matches for \"$query\"", color = TextDim) }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(if (isTv) 130.dp else 105.dp), mod, state = searchGrid,
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Grouped like Infuse: films, shows, collections, people. Headers span the grid.
                fun header(text: String) = item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }, key = "h:$text") {
                    Text(text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                }
                fun titles(list: List<com.ronimus.marquee.model.Title>) = items(list, key = { it.id }) { t ->
                    PosterCard(t, card, progressFor(t, state), onClick = { vm.rememberSearch(query); vm.navigate(Screen.Details(t.id)) },
                        onFocused = { searchMemory.focusId = t.id },
                        modifier = if (t.id == searchMemory.focusId) Modifier.focusRequester(searchRestore) else Modifier)
                }
                if (groups.movies.isNotEmpty()) { header("Films · ${groups.movies.size}"); titles(groups.movies) }
                if (groups.shows.isNotEmpty()) { header("Shows · ${groups.shows.size}"); titles(groups.shows) }
                if (groups.collections.isNotEmpty()) {
                    header("Collections · ${groups.collections.size}")
                    items(groups.collections, key = { "c:" + it.id }) { c ->
                        CollectionCard(c, card.value.toInt()) { vm.rememberSearch(query); vm.navigate(Screen.Collection(c.id)) }
                    }
                }
                if (groups.people.isNotEmpty()) {
                    header("People · ${groups.people.size}")
                    items(groups.people, key = { "p:" + it.id }) { p ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Focusable(onClick = { vm.rememberSearch(query); vm.navigate(Screen.Person(p.id, p.name)) }, shape = androidx.compose.foundation.shape.CircleShape, focusScale = 1.08f) {
                                Box(Modifier.size(card * 0.8f).background(SurfaceRaised, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                                    if (p.photo != null) coil.compose.AsyncImage(p.photo, p.name, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    else Text(p.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(p.name, color = Color.White, fontSize = 12.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 6.dp).width(card))
                        }
                    }
                }
                if (outside.isNotEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.padding(top = 8.dp)) {
                            Text("Not in your library", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("Select one to add it to your Wanted list (Settings → Wanted list).", color = TextDim, fontSize = 12.sp)
                        }
                    }
                    items(outside, key = { (c, show) -> (if (show) "otv:" else "omv:") + c.id }) { (c, show) ->
                        val wanted = com.ronimus.marquee.data.WantedList.has(state, c.id, show)
                        Column {
                            Focusable(onClick = { vm.toggleWanted(vm.wantedFrom(c, show)) }, shape = RoundedCornerShape(6.dp)) { focused ->
                                Box(Modifier.size(card, card * 1.5f).background(SurfaceRaised)) {
                                    if (c.poster != null) coil.compose.AsyncImage(c.poster, c.title, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = if (focused) 1f else 0.6f)
                                    else Text(c.title, color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(6.dp))
                                    Text(
                                        if (wanted) "✓ Wanted" else "+ Want",
                                        color = if (wanted) Color(0xFF81C784) else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC000000)).padding(4.dp),
                                    )
                                }
                            }
                            Text(c.title + (c.year?.let { " ($it)" } ?: "") + if (show) " · TV" else "", color = TextDim, fontSize = 11.sp, maxLines = 2, modifier = Modifier.padding(top = 4.dp).width(card))
                        }
                    }
                }
            }
        }
    }

    if (isTv) {
        Column(Modifier.fillMaxSize().background(Surface).padding(horizontal = 24.dp, vertical = 12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
              TopNav(vm, "Search", Modifier.weight(1f))
              ActionButton(if (active) "Filters · On" else "Filters", null, { filtersOpen = true })
          }
          Row(Modifier.fillMaxSize()) {
            // Sized to fit a 1080p TV's height with room to spare: one line of query text, the
            // microphone as a key in the last row, 44dp keys.
            Column(Modifier.width(310.dp)) {
                val listening by vm.voiceListening.collectAsState()
                Text(
                    if (listening) "Listening… (OK to stop)" else query.ifEmpty { "Search titles, years, genres, people" },
                    color = if (query.isEmpty() || listening) TextDim else Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                TvKeyboard(
                    onKey = { vm.searchQuery.value = query + it },
                    onBackspace = { vm.searchQuery.value = query.dropLast(1) },
                    onClear = { vm.searchQuery.value = "" },
                    onVoice = { vm.startVoiceSearch() },
                )
            }
            grid(Modifier.weight(1f).fillMaxSize())
          }
        }
    } else {
        val focus = remember { FocusRequester() }
        Column(Modifier.fillMaxSize().background(Surface).statusBarsPadding()) {
            TopNav(vm, modifier = Modifier.padding(horizontal = 12.dp))
            OutlinedTextField(
                value = query, onValueChange = { vm.searchQuery.value = it }, singleLine = true,
                placeholder = { Text("Titles, years, genres, episodes") },
                trailingIcon = {
                    androidx.compose.material3.IconButton(onClick = { vm.startVoiceSearch() }) {
                        androidx.compose.material3.Icon(MicIcon, contentDescription = "Voice search", tint = Color.White)
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp).focusRequester(focus),
            )
            ActionButton(if (active) "Filters · On" else "Filters", null, { filtersOpen = true }, modifier = Modifier.padding(horizontal = 16.dp))
            grid(Modifier.fillMaxSize())
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
    if (filtersOpen) SmartSearchDialog(kind, quality, watch, genre, genres, onApply = { k, q, w, g ->
        kind = k; quality = q; watch = w; genre = g; filtersOpen = false
    }, onClose = { filtersOpen = false })
}

/** D-pad keyboard: the system TV keyboard covers half the screen and hides results while typing. */
@Composable
private fun TvKeyboard(onKey: (String) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit, onVoice: () -> Unit) {
    val rows = listOf("abcdef", "ghijkl", "mnopqr", "stuvwx", "yz1234", "567890")
    val first = remember { FocusRequester() }
    val key = 44.dp
    val gap = 5.dp
    val wide = (key * 6 + gap * 5 - gap * 3) / 4 // four keys across the bottom row
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
        rows.forEachIndexed { r, keys ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                keys.forEachIndexed { i, ch ->
                    Key(ch.uppercase(), Modifier.size(key).then(if (r == 0 && i == 0) Modifier.focusRequester(first) else Modifier)) { onKey(ch.toString()) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            Key("Space", Modifier.size(wide, key)) { onKey(" ") }
            Key("⌫", Modifier.size(wide, key), onBackspace)
            Key("Clear", Modifier.size(wide, key), onClear)
            Key("🎤", Modifier.size(wide, key), onVoice)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun Key(label: String, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(6.dp), focusScale = 1.08f) { focused ->
        Box(Modifier.fillMaxSize().background(if (focused) Color.White else SurfaceRaised), contentAlignment = Alignment.Center) {
            Text(label, color = if (focused) Color.Black else Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
