package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.data.Help

/**
 * Settings → Help. Topics on the left, answers on the right; on the TV, moving onto a topic shows it,
 * and every answer is a focusable card so the D-pad scrolls through them. Narrow screens show one pane at a time.
 */
@Composable
fun HelpScreen(vm: AppViewModel) {
    val isTv = LocalIsTv.current
    var topicId by remember { mutableStateOf(Help.topics.first().id) }
    var openOnPhone by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val firstTopic = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(40); runCatching { firstTopic.requestFocus() } }

    BoxWithConstraints(Modifier.fillMaxSize().background(Surface).statusBarsPadding()) {
        val twoPane = isTv || maxWidth >= 700.dp
        androidx.activity.compose.BackHandler(enabled = !twoPane && openOnPhone) { openOnPhone = false }
        val outer = if (isTv) PaddingValues(horizontal = TV_SAFE_H, vertical = TV_SAFE_V) else PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        Column(Modifier.fillMaxSize().padding(outer)) {
            if (!isTv) TopNav(vm, "Help")
            else Text("Help", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
            if (!isTv) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true,
                    placeholder = { Text("Search help") },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            val searching = query.isNotBlank()
            if (searching) {
                val hits = remember(query) { Help.search(query) }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
                    if (hits.isEmpty()) item { Text("Nothing found for \"$query\".", color = TextDim, fontSize = 16.sp) }
                    items(hits, key = { it.first.id + "/" + it.second.question }) { (t, item) -> AnswerCard(item, t.title) }
                }
            } else Row(Modifier.fillMaxSize()) {
                if (twoPane || !openOnPhone) {
                    LazyColumn(
                        Modifier.fillMaxHeight().then(if (twoPane) Modifier.width(if (isTv) 300.dp else 280.dp) else Modifier.fillMaxWidth()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 32.dp, end = 12.dp),
                    ) {
                        items(Help.topics, key = { it.id }) { t ->
                            val selected = t.id == topicId
                            Focusable(
                                onClick = { topicId = t.id; openOnPhone = true },
                                onFocused = if (isTv) ({ topicId = t.id }) else null,
                                shape = RoundedCornerShape(10.dp), focusScale = 1.02f,
                                modifier = (if (t == Help.topics.first()) Modifier.focusRequester(firstTopic) else Modifier).fillMaxWidth(),
                            ) { focused ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .background(if (focused) Color.White else if (selected && twoPane) SurfaceRaised else Color.Transparent)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text(t.title, color = if (focused) Color.Black else Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                    Text(t.summary, color = if (focused) Color(0xFF333333) else TextDim, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
                if (twoPane || openOnPhone) {
                    val topic = Help.topic(topicId) ?: Help.topics.first()
                    val listState = rememberLazyListState()
                    LaunchedEffect(topicId) { listState.scrollToItem(0) }
                    LazyColumn(
                        Modifier.fillMaxSize().padding(start = if (twoPane) 12.dp else 0.dp),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 48.dp),
                    ) {
                        item(key = "title") {
                            Column {
                                if (!twoPane) {
                                    Focusable(onClick = { openOnPhone = false }) {
                                        Text("‹ All topics", color = TextDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 6.dp))
                                    }
                                }
                                Text(topic.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                            }
                        }
                        items(topic.items, key = { topic.id + "/" + it.question }) { AnswerCard(it, null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnswerCard(item: Help.Item, topicTitle: String?) {
    // Focusable so the D-pad can walk down long answers; clicking does nothing.
    Focusable(onClick = {}, shape = RoundedCornerShape(12.dp), focusScale = 1f, modifier = Modifier.fillMaxWidth()) { focused ->
        Column(
            Modifier.fillMaxWidth()
                .background(if (focused) Color(0xFF3A3A3A) else SurfaceRaised)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            if (topicTitle != null) Text(topicTitle.uppercase(), color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(item.question, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(item.answer, color = Color(0xFFD6D6D6), fontSize = 16.sp, lineHeight = 23.sp)
        }
    }
}
