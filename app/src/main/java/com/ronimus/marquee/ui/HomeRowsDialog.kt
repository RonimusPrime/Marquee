package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ronimus.marquee.data.HomeLayout

/** Show, hide and reorder Home's rows. Every change is saved at once; Reset returns to Home's own order. */
@Composable
fun HomeRowsDialog(vm: AppViewModel, onClose: () -> Unit) {
    val settings by vm.settings.collectAsState()
    // Rebuilt when custom rows change, so a new row appears in the list straight away.
    val natural = remember(settings.customRows) { vm.homeRowNames() }
    val start = vm.settings.value
    var editing by remember { mutableStateOf<com.ronimus.marquee.data.CustomRow?>(null) }
    var creating by remember { mutableStateOf(false) }
    val customByName = settings.customRows.associateBy { it.name }
    var order by remember { mutableStateOf(HomeLayout.arrange(natural, start.homeOrder, emptyList())) }
    var hidden by remember { mutableStateOf(HomeLayout.effectiveHidden(natural, start.homeOrder, start.homeHidden)) }
    // After a move, focus follows the row that moved (same button), not the slot it left.
    var follow by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val requesters = remember { HashMap<Pair<String, Int>, FocusRequester>() }
    fun req(name: String, button: Int) = requesters.getOrPut(name to button) { FocusRequester() }

    LaunchedEffect(natural) {
        // New custom rows join where Home would put them; deleted ones drop out.
        order = HomeLayout.arrange(natural, order, emptyList())
    }

    fun save(newOrder: List<String>, newHidden: Set<String>) {
        order = newOrder; hidden = newHidden
        vm.setHomeLayout(newOrder, newHidden.toList())
    }
    fun move(i: Int, by: Int) {
        val j = i + by
        if (j !in order.indices) return
        val name = order[i]
        save(order.toMutableList().apply { removeAt(i); add(j, name) }, hidden)
        follow = name to (if (by < 0) 1 else 2)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF141414)).padding(horizontal = TV_SAFE_H, vertical = TV_SAFE_V)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Home rows", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                    Text("Hide rows you don't use and move the ones you do. Smart rows start hidden: switch on the ones you want. "New row" makes your own row from rules (genres, decades, rating, 4K, unwatched). Changes apply as you make them.", color = TextDim, fontSize = 13.sp)
                }
                TextButton(onClick = { creating = true }) { Text("New row") }
                TextButton(onClick = { save(natural, natural.filter { HomeLayout.isOptIn(it) }.toSet()) }) { Text("Reset") }
                TextButton(onClick = onClose) { Text("Done") }
            }
            val empty = settings.customRows.filter { it.name !in natural }
            if (empty.isNotEmpty()) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("No titles match yet:", color = TextDim, fontSize = 13.sp)
                empty.forEach { cr -> RowChip(cr.name, Modifier.width(180.dp)) { editing = cr } }
            }
            LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(order, key = { _, name -> name }) { i, name ->
                    val isHidden = name in hidden
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222)).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(name, color = if (isHidden) TextDim else Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            if (HomeLayout.isOptIn(name)) Text("Smart row", color = Accent, fontSize = 11.sp)
                            if (name in customByName) Text("Your row", color = Accent, fontSize = 11.sp)
                        }
                        RowChip(if (isHidden) "Hidden" else "Shown", Modifier.width(110.dp).focusRequester(req(name, 0))) {
                            save(order, if (isHidden) hidden - name else hidden + name)
                        }
                        RowChip("Move up", Modifier.width(110.dp).focusRequester(req(name, 1)), enabled = i > 0) { move(i, -1) }
                        RowChip("Move down", Modifier.width(120.dp).focusRequester(req(name, 2)), enabled = i < order.lastIndex) { move(i, 1) }
                        customByName[name]?.let { cr -> RowChip("Edit", Modifier.width(80.dp)) { editing = cr } }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { order.firstOrNull()?.let { runCatching { req(it, 0).requestFocus() } } }
    if (creating) CustomRowDialog(vm, null) { creating = false }
    editing?.let { cr -> CustomRowDialog(vm, cr) { editing = null } }
    LaunchedEffect(order, follow) {
        val f = follow ?: return@LaunchedEffect
        // At the top or bottom the button it was on is disabled; land on the other move button instead.
        val idx = order.indexOf(f.first)
        val button = when {
            f.second == 1 && idx == 0 -> 2
            f.second == 2 && idx == order.lastIndex -> 1
            else -> f.second
        }
        runCatching { req(f.first, button).requestFocus() }
        follow = null
    }
}

@Composable
private fun RowChip(text: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Focusable(onClick = { if (enabled) onClick() }, modifier = modifier, shape = RoundedCornerShape(16.dp), focusScale = 1.04f) { focused ->
        Text(
            text,
            color = when { focused -> Color.Black; enabled -> Color.White; else -> Color(0x55FFFFFF) },
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().background(if (focused) Color.White else Color(0x22FFFFFF), RoundedCornerShape(16.dp)).padding(vertical = 8.dp),
        )
    }
}
