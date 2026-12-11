package com.ronimus.marquee.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Choose a backdrop from moments in the video (Artwork check → From the video). */
@Composable
fun FramePickDialog(vm: AppViewModel) {
    val ui by vm.framePick.collectAsState()
    val u = ui ?: return
    val first = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { vm.closeFramePick() },
        title = { Text("Backdrop for ${u.label}") },
        text = {
            when (u) {
                is AppViewModel.FramePickUi.Loading -> Column {
                    Text("Reading pictures from the video… ${u.got} of ${u.total}", color = TextDim)
                    LinearProgressIndicator(progress = { if (u.total == 0) 0f else u.got.toFloat() / u.total }, modifier = Modifier.padding(top = 12.dp))
                }
                is AppViewModel.FramePickUi.Saving -> Text("Saving to the NAS…", color = TextDim)
                is AppViewModel.FramePickUi.Failed -> Text(u.why)
                is AppViewModel.FramePickUi.Ready -> Column {
                    Text("Pick one. It's saved next to the video as a new picture; no file is replaced.", color = TextDim, fontSize = 13.sp)
                    LaunchedEffect(Unit) { kotlinx.coroutines.delay(50); runCatching { first.requestFocus() } }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
                        modifier = Modifier.width(720.dp),
                    ) {
                        itemsIndexed(u.frames) { i, bmp ->
                            val image = remember(bmp) { bmp.asImageBitmap() }
                            Focusable(
                                onClick = { vm.saveBackdropFrame(i) },
                                shape = RoundedCornerShape(8.dp),
                                modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                            ) {
                                Image(image, contentDescription = "Picture ${i + 1}", contentScale = ContentScale.Crop, modifier = Modifier.width(256.dp).height(144.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.closeFramePick() }) { Text(if (u is AppViewModel.FramePickUi.Failed) "OK" else "Cancel") } },
    )
}
