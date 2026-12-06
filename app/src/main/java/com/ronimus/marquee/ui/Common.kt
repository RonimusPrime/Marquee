package com.ronimus.marquee.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ronimus.marquee.model.Title

val Accent = Color(0xFFE50914)
val Surface = Color(0xFF141414)
val SurfaceRaised = Color(0xFF232323)
val TextDim = Color(0xFFB3B3B3)

/** True on Android TV / Google TV; drives D-pad layout versus touch layout. */
val LocalIsTv = staticCompositionLocalOf { false }

@Composable
fun MarqueeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, onPrimary = Color.White, background = Surface, surface = Surface,
            surfaceVariant = SurfaceRaised, onSurface = Color.White, onSurfaceVariant = TextDim, secondary = Color.White,
        ),
        content = content,
    )
}

/**
 * The one focus/click surface used everywhere: scales and outlines on D-pad focus, plain tap on
 * touch screens. [onFocused] lets rows drive the hero banner.
 */
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(8.dp),
    focusScale: Float = 1.06f,
    onFocused: (() -> Unit)? = null,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "focusScale")
    Box(
        modifier
            .scale(scale)
            .clip(shape)
            .then(if (focused) Modifier.border(3.dp, Color.White, shape) else Modifier)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) { content(focused) }
}

@Composable
fun PosterCard(
    title: Title,
    width: Dp,
    progress: Float?,
    onClick: () -> Unit,
    onFocused: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier.width(width)) {
        Focusable(onClick = onClick, onFocused = onFocused, modifier = Modifier.width(width).height(width * 1.5f)) {
            Box(Modifier.fillMaxSize().background(SurfaceRaised)) {
                val poster = title.meta?.poster
                if (poster != null) {
                    AsyncImage(model = poster, contentDescription = title.displayTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(
                        title.displayTitle, color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(8.dp), maxLines = 4, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomStart))
            }
        }
    }
}

@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(Accent))
    }
}

@Composable
fun ActionButton(text: String, icon: ImageVector?, onClick: () -> Unit, primary: Boolean = false, modifier: Modifier = Modifier) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(6.dp), focusScale = 1.04f, modifier = modifier) { focused ->
        Row(
            Modifier
                .background(if (primary || focused) Color.White else Color(0x33FFFFFF))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fg = if (primary || focused) Color.Black else Color.White
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
    }
}

val heroGradient = Brush.verticalGradient(listOf(Color.Transparent, Surface))
val heroSideGradient = Brush.horizontalGradient(listOf(Surface, Color(0xCC141414), Color.Transparent))

fun Title.subtitleLine(): String = buildList {
    displayYear?.let { add(it.toString()) }
    meta?.rating?.let { add("★ %.1f".format(it)) }
    meta?.genres?.take(3)?.joinToString(" · ")?.takeIf { it.isNotEmpty() }?.let { add(it) }
}.joinToString("   ")
