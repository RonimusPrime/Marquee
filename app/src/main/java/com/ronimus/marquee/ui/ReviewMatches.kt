package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

/**
 * Every title whose match isn't certain: file name, what it was matched to, and the poster. "Correct"
 * confirms the match (saved like Fix Info, .nfo written); "Fix…" opens Fix Info searching the file's name.
 */
@Composable
fun ReviewMatchesDialog(vm: AppViewModel, onClose: () -> Unit) {
    val lib by vm.library.collectAsState()
    val items = remember(lib) { vm.reviewItems(lib) }
    var fixing by remember { mutableStateOf<AppViewModel.ReviewItem?>(null) }
    val first = remember { FocusRequester() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Review matches (${items.size})", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text("Correct = the poster and title are right for this file. Fix… = search again. Confirmed titles are organized on the next Organize run.",
                        color = TextDim, fontSize = 13.sp)
                }
                TextButton(onClick = onClose) { Text("Done") }
            }
            if (items.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Every match is certain.", color = Color.White) }
            } else {
                LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items, key = { it.title.id }) { item ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222)).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(Modifier.size(54.dp, 80.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF333333))) {
                                if (item.poster != null) AsyncImage(item.poster, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                            Column(Modifier.weight(1f)) {
                                Text(item.matched ?: "Not matched", color = if (item.matched == null) Color(0xFFFF8A80) else Color.White,
                                    fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Read from file as: ${item.parsed}", color = TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.file, color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (item.matched != null) {
                                TextButton(
                                    onClick = { vm.confirmMatch(item.title) },
                                    modifier = if (item == items.first()) Modifier.focusRequester(first) else Modifier,
                                ) { Text("Correct") }
                            }
                            TextButton(
                                onClick = { fixing = item },
                                modifier = if (item == items.first() && item.matched == null) Modifier.focusRequester(first) else Modifier,
                            ) { Text("Fix…") }
                        }
                    }
                }
                LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            }
        }
    }
    fixing?.let { item ->
        FixMatchDialog(vm, item.title, onClose = { fixing = null },
            initialQuery = item.title.title, initialYear = item.title.year)
    }
}
