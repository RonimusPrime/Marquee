package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ronimus.marquee.data.MovieCollection
import com.ronimus.marquee.model.CustomCollection

/**
 * Pick a collection's poster and backdrop: automatic, a 2×2 mosaic, any member's artwork, or your own
 * pictures from <NAS>/.marquee/collections. Changes apply as soon as you pick.
 */
@Composable
fun CollectionArtDialog(vm: AppViewModel, collection: MovieCollection, onDismiss: () -> Unit) {
    var backdrops by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf<AppViewModel.CollectionArtFolder?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { folder = vm.collectionArtFolder(); loading = false }
    // Current choice as stored (not the automatic fallback), so "Automatic" can show as selected.
    val userState by vm.userState.collectAsState()
    val stored = userState.collections[collection.id]
    fun pick(poster: String?, backdrop: String?) = vm.setCollectionArt(collection.id, collection.name, poster, backdrop)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Artwork · ${collection.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Poster", null, { backdrops = false }, primary = !backdrops)
                    ActionButton("Backdrop", null, { backdrops = true }, primary = backdrops)
                }
                val own = folder?.images.orEmpty()
                val members = if (backdrops) collection.titles.mapNotNull { it.backdropUrl } else collection.titles.mapNotNull { it.posterUrl }
                val current = if (backdrops) stored?.backdrop else stored?.poster
                val w = if (backdrops) 200.dp else 100.dp
                val h = if (backdrops) 112.dp else 150.dp
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
                    item(key = "auto") {
                        Choice("Automatic", current == null, w, h, { if (backdrops) pick(stored?.poster, null) else pick(null, stored?.backdrop) }) {
                            Text("Automatic", color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(6.dp))
                        }
                    }
                    if (!backdrops && collection.titles.size >= 2) item(key = "mosaic") {
                        Choice("Mosaic", current == CustomCollection.MOSAIC, w, h, { pick(CustomCollection.MOSAIC, stored?.backdrop) }) {
                            CollectionMosaic(collection.mosaic, Modifier.fillMaxSize())
                        }
                    }
                    items(own, key = { "own:$it" }) { url ->
                        Choice("Your picture", current == url, w, h, { if (backdrops) pick(stored?.poster, url) else pick(url, stored?.backdrop) }) {
                            AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                    items(members.distinct(), key = { "m:$it" }) { url ->
                        Choice("", current == url, w, h, { if (backdrops) pick(stored?.poster, url) else pick(url, stored?.backdrop) }) {
                            AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                val f = folder
                Text(
                    when {
                        loading -> "Looking for your own pictures…"
                        f == null -> "Your own pictures can be used once a NAS folder is added."
                        else -> "Your own pictures: put JPG or PNG files in ${f.display} (posters tall 2:3, backdrops wide 16:9), then open this again."
                    },
                    color = TextDim, fontSize = 12.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Column {
        Focusable(onClick = onClick, shape = RoundedCornerShape(6.dp), focusScale = 1.06f) {
            Box(Modifier.width(w).height(h).background(Color(0xFF2A2A2A)), content = content)
        }
        Text(
            if (selected) "✓ In use" else label, color = if (selected) Accent else TextDim, fontSize = 11.sp,
            modifier = Modifier.padding(top = 4.dp).width(w), maxLines = 1,
        )
    }
}
