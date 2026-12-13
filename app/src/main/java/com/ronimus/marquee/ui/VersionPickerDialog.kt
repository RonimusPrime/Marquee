package com.ronimus.marquee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ronimus.marquee.data.MediaTags
import com.ronimus.marquee.model.UserState

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun VersionPickerDialog(vm: AppViewModel, prompt: AppViewModel.VersionPrompt, state: UserState) {
    val files = prompt.movie.allFiles
    val focus = remember(prompt) { List(files.size + 1) { FocusRequester() } }
    var labels by remember(prompt) { mutableStateOf(files.map(vm::cachedVersionLabel)) }
    val highest = files.mapNotNull(vm::knownHeight).maxOrNull()
    val smallest = files.filter { it.size > 0 }.minOfOrNull { it.size }
    Dialog(onDismissRequest = vm::dismissVersionPrompt) {
        Column(Modifier.ignoreHeldOk().width(460.dp).background(Color(0xFF1C1C1C), RoundedCornerShape(12.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Select version · Compare editions", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(prompt.movie.displayTitle, color = TextDim, fontSize = 14.sp)
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                files.forEachIndexed { i, file ->
                    val tags = (vm.cachedProbedTags(file) ?: MediaTags.parse(file.fileName)).take(5).joinToString(" · ")
                    val size = if (file.size > 0) "%.1f GiB".format(file.size / 1_073_741_824.0) else "Size unknown"
                    val duration = prompt.movie.meta?.runtimeMin?.toLong()?.times(60_000L)
                    val rate = com.ronimus.marquee.data.PlaybackDoctor.averageBitrate(file.size, duration ?: 0L)
                    val badges = listOfNotNull(
                        "Highest resolution".takeIf { highest != null && vm.knownHeight(file) == highest },
                        "Smallest file".takeIf { smallest != null && file.size == smallest },
                    ).joinToString(" · ")
                    val progress = state.progress[file.key]
                    val note = when {
                        prompt.fromStart -> "Start from beginning"
                        progress?.inProgress == true -> "Resume · ${(progress.fraction * 100).toInt()}% watched"
                        progress?.watched == true -> "Play again · watched"
                        else -> "Play from beginning"
                    }
                    SettingRow(labels.getOrElse(i) { vm.cachedVersionLabel(file) },
                        listOf(tags, size, rate?.let { "Est. avg %.1f Mbit/s".format(it / 1_000_000.0) }.orEmpty(), badges, note, file.fileName, "${file.host}/${file.share}").filter { it.isNotBlank() }.joinToString(" · "),
                        Modifier.focusRequester(focus[i]).focusProperties {
                            up = if (i > 0) focus[i - 1] else FocusRequester.Cancel
                            down = focus[i + 1]
                        }) {
                        vm.play(prompt.movie, fromStart = prompt.fromStart, option = prompt.option, version = file)
                    }
                }
            }
            SettingRow("Cancel", "", Modifier.focusRequester(focus.last()).focusProperties {
                up = focus[files.lastIndex]
                down = FocusRequester.Cancel
            }) { vm.dismissVersionPrompt() }
        }
        LaunchedEffect(prompt) {
            kotlinx.coroutines.delay(80)
            runCatching { focus.first().requestFocus() }
        }
        LaunchedEffect(prompt.movie) { labels = vm.versionLabels(prompt.movie) }
    }
}
