package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/** An actor's (or director's) page: photo, short bio, and every film or show of theirs in the library. */
@Composable
fun PersonScreen(vm: AppViewModel, personId: Int, name: String) {
    val isTv = LocalIsTv.current
    val state by vm.userState.collectAsState()
    var page by remember(personId, name) { mutableStateOf<AppViewModel.PersonPage?>(null) }
    var error by remember(personId, name) { mutableStateOf<String?>(null) }
    LaunchedEffect(personId, name) {
        runCatching { vm.personPage(personId, name) }.onSuccess { page = it }.onFailure { error = it.message ?: it.javaClass.simpleName }
    }
    val firstCard = remember { FocusRequester() }
    val memory = vm.homeMemory("person:$personId")
    val gridState = rememberRestoringGrid(memory)
    val restore = remember { FocusRequester() }
    val cardWidth = sized(110, 130, 140)

    Box(Modifier.fillMaxSize().background(Surface)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive((cardWidth + 16).dp),
            state = gridState,
            contentPadding = if (isTv) PaddingValues(start = TV_SAFE_H, end = TV_SAFE_H, top = TV_SAFE_V, bottom = 48.dp)
            else PaddingValues(start = sized(16.dp, 32.dp, 32.dp), end = sized(16.dp, 32.dp, 32.dp), top = 12.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    TopNav(vm)
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(sized(96.dp, 120.dp, 140.dp)).clip(CircleShape).background(Color(0xFF333333)), contentAlignment = Alignment.Center) {
                            val photo = page?.credits?.photo
                            if (photo != null) AsyncImage(photo, name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text(name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(page?.credits?.name ?: name, color = Color.White, fontSize = sized(24.sp, 30.sp, 34.sp), fontWeight = FontWeight.Black)
                            page?.credits?.department?.let { Text(it, color = TextDim, fontSize = 14.sp) }
                            page?.credits?.bio?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = Color(0xFFDDDDDD), fontSize = 14.sp, lineHeight = 20.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                    Text(
                        when {
                            error != null -> "Couldn't load: $error"
                            page == null -> "Looking through your library…"
                            page!!.titles.isEmpty() -> "Nothing of theirs is in your library."
                            else -> "In your library (${page!!.titles.size})"
                        },
                        color = if (error != null) Color(0xFFFF8A80) else Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            }
            val titles = page?.titles.orEmpty()
            items(titles, key = { it.id }) { t ->
                Column {
                    PosterCard(t, cardWidth.dp, progressFor(t, state), onClick = { vm.navigate(Screen.Details(t.id)) }, watched = isWatched(t, state),
                        onFocused = { memory.focusId = t.id },
                        modifier = Modifier
                            .then(if (t.id == titles.first().id) Modifier.focusRequester(firstCard) else Modifier)
                            .then(if (t.id == memory.focusId) Modifier.focusRequester(restore) else Modifier))
                    Text(t.displayTitle, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    t.displayYear?.let { Text(it.toString(), color = TextDim, fontSize = 11.sp) }
                }
            }
        }
        LaunchedEffect(page?.titles?.isNotEmpty()) {
            if (page?.titles?.isNotEmpty() == true) {
                kotlinx.coroutines.delay(50)
                if (page?.titles?.none { it.id == memory.focusId } != false || runCatching { restore.requestFocus() }.isFailure) runCatching { firstCard.requestFocus() }
            }
        }
    }
}
