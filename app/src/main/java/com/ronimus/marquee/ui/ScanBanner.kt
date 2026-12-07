package com.ronimus.marquee.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.data.ScanState
import kotlinx.coroutines.delay

/**
 * Always-visible pill while a scan runs ("Scanning · Fetching posters · 312"), then a short
 * summary when it finishes. Sits above every screen except the player.
 */
@Composable
fun ScanBanner(vm: AppViewModel, modifier: Modifier = Modifier) {
    val scan by vm.scan.collectAsState()
    val library by vm.library.collectAsState()
    var summary by remember { mutableStateOf<String?>(null) }
    var wasScanning by remember { mutableStateOf(false) }

    LaunchedEffect(scan) {
        when (val s = scan) {
            is ScanState.Scanning -> wasScanning = true
            is ScanState.Done -> if (wasScanning) {
                wasScanning = false
                summary = "Scan complete · ${library.movies.size} movies, ${library.shows.size} shows" +
                    if (s.warnings.isNotEmpty()) " · ${s.warnings.size} warning(s) in Settings" else ""
                delay(6000)
                summary = null
            }
            ScanState.Idle -> {}
        }
    }

    val text = when (val s = scan) {
        is ScanState.Scanning -> "${s.phase}: ${s.found}" + (s.total?.let { " of $it" } ?: "")
        else -> summary
    }
    Box(modifier.fillMaxWidth().statusBarsPadding().padding(top = 10.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(visible = text != null, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.background(Color(0xE6202020), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (scan is ScanState.Scanning) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                    Text("  Scanning library — ", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(text.orEmpty(), color = Color.White, fontSize = 13.sp)
            }
        }
    }
}
