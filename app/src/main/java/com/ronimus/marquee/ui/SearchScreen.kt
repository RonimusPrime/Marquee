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
import androidx.compose.runtime.remember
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
    val results = remember(library, query, state) { LibrarySearch.search(library.titles.filterNot { state.isHidden(it.id) }, query) }
    val isTv = LocalIsTv.current

    val grid: @Composable (Modifier) -> Unit = { mod ->
        if (query.isNotBlank() && results.isEmpty()) {
            Box(mod, contentAlignment = Alignment.Center) { Text("No matches for \"$query\"", color = TextDim) }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(if (isTv) 130.dp else 105.dp), mod,
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(results, key = { it.id }) { t ->
                    PosterCard(t, if (isTv) 130.dp else 105.dp, progressFor(t, state), onClick = { vm.navigate(Screen.Details(t.id)) })
                }
            }
        }
    }

    if (isTv) {
        Column(Modifier.fillMaxSize().background(Surface).padding(horizontal = 24.dp, vertical = 12.dp)) {
          TopNav(vm, "Search")
          Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(360.dp)) {
                Text(query.ifEmpty { "Search titles, years, genres, episodes" }, color = if (query.isEmpty()) TextDim else Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                val listening by vm.voiceListening.collectAsState()
                ActionButton(if (listening) "Listening… (OK to stop)" else "Speak", MicIcon, { vm.startVoiceSearch() }, primary = true, modifier = Modifier.padding(top = 12.dp))
                TvKeyboard(
                    onKey = { vm.searchQuery.value = query + it },
                    onBackspace = { vm.searchQuery.value = query.dropLast(1) },
                    onClear = { vm.searchQuery.value = "" },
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
            grid(Modifier.fillMaxSize())
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

/** D-pad keyboard: the system TV keyboard covers half the screen and hides results while typing. */
@Composable
private fun TvKeyboard(onKey: (String) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit) {
    val rows = listOf("abcdef", "ghijkl", "mnopqr", "stuvwx", "yz1234", "567890")
    val first = remember { FocusRequester() }
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { r, keys ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                keys.forEachIndexed { i, ch ->
                    Key(ch.uppercase(), Modifier.size(52.dp).then(if (r == 0 && i == 0) Modifier.focusRequester(first) else Modifier)) { onKey(ch.toString()) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Key("Space", Modifier.width(110.dp).size(110.dp, 52.dp)) { onKey(" ") }
            Key("⌫", Modifier.size(110.dp, 52.dp), onBackspace)
            Key("Clear", Modifier.size(110.dp, 52.dp), onClear)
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
