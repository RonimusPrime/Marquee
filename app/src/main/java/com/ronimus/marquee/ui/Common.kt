package com.ronimus.marquee.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.sizeIn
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

/**
 * One motion for all scrolling: a critically damped spring. Unlike a fixed-length tween it keeps its
 * velocity when a new focus request arrives mid-scroll (holding the D-pad), so it glides instead of
 * restarting on every step.
 */
val Glide: androidx.compose.animation.core.AnimationSpec<Float> =
    androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 420f)

/**
 * Default scroll-to-focus for lists and grids on TV: don't move while the focused item sits comfortably
 * inside the view; otherwise bring it in with a margin so it never hugs the screen edge.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
object SmoothBringIntoView : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> get() = Glide
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = containerSize * 0.12f
        val trailing = offset + size
        return when {
            offset >= margin && trailing <= containerSize - margin -> 0f
            size > containerSize - 2 * margin -> offset - (containerSize - size) / 2
            offset < margin -> offset - margin
            else -> trailing - (containerSize - margin)
        }
    }
}

/** Material "shuffle" glyph (Apache-2.0 icon path); the core icon set doesn't include it. */
val ShuffleIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder("Shuffle", 24.dp, 24.dp, 24f, 24f).addPath(
        androidx.compose.ui.graphics.vector.PathParser().parsePathString(
            "M10.59,9.17L5.41,4 4,5.41l5.17,5.17 1.42,-1.41zM14.5,4l2.04,2.04L4,18.59 5.41,20 17.96,7.46 20,9.5L20,4h-5.5zM14.83,13.41l-1.41,1.41 3.13,3.13L14.5,20L20,20v-5.5l-2.04,2.04 -3.13,-3.13z",
        ).toNodes(),
        fill = androidx.compose.ui.graphics.SolidColor(Color.White),
    ).build()
}

/** True on Android TV / Google TV; drives D-pad layout versus touch layout. */
val LocalIsTv = staticCompositionLocalOf { false }

/** First-seen time per file key (see LibraryRepository.firstSeen), for the NEW badge. */
val LocalFirstSeen = androidx.compose.runtime.compositionLocalOf<Map<String, Long>> { emptyMap() }

/**
 * For menus opened by holding OK: the held button's repeats and release reach the menu too. This
 * ignores OK until a fresh press, so it can't "click" the first option.
 */
@Composable
fun Modifier.ignoreHeldOk(): Modifier {
    var armed by remember { mutableStateOf(false) }
    return this.onPreviewKeyEvent { e ->
        val k = e.nativeKeyEvent
        val ok = k.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k.keyCode == android.view.KeyEvent.KEYCODE_ENTER
        if (!ok || armed) false
        else if (k.action == android.view.KeyEvent.ACTION_DOWN && k.repeatCount == 0) { armed = true; false }
        else true
    }
}

/** Opens the quick-actions menu for a title (hold OK on the remote, or long-press on touch). Null = none. */
val LocalTitleMenu = androidx.compose.runtime.staticCompositionLocalOf<((Title) -> Unit)?> { null }

/** Unwatched and added to the library in the last 7 days. */
fun isNewTitle(t: Title, seen: Map<String, Long>, watched: Boolean): Boolean {
    if (watched) return false
    val cutoff = System.currentTimeMillis() - 7 * 24 * 3_600_000L
    val keys = when (t) { is com.ronimus.marquee.model.Movie -> t.allFiles.map { it.key }; is com.ronimus.marquee.model.Show -> t.episodes.map { it.file.key } }
    return keys.any { (seen[it] ?: 0L) > cutoff }
}

/** Picks a size by device class. Tablet = smallest width ≥ 600dp (stable across rotation). */
@Composable
fun <T> sized(phone: T, tablet: T, tv: T): T = when {
    LocalIsTv.current -> tv
    androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600 -> tablet
    else -> phone
}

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
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(8.dp),
    focusScale: Float = 1.06f,
    onFocused: (() -> Unit)? = null,
    /** Hold OK on the remote, or long-press on touch. */
    onLongClick: (() -> Unit)? = null,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    // Remote: OK held past its first auto-repeat is a long press; the release that follows mustn't click.
    var longPressed by remember { mutableStateOf(false) }
    val keyLongPress = if (onLongClick == null) Modifier else Modifier.onPreviewKeyEvent { e ->
        val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
        if (!ok) return@onPreviewKeyEvent false
        when (e.nativeKeyEvent.action) {
            android.view.KeyEvent.ACTION_DOWN -> when {
                e.nativeKeyEvent.repeatCount == 0 -> { longPressed = false; false }
                !longPressed -> { longPressed = true; onLongClick(); true }
                else -> true
            }
            android.view.KeyEvent.ACTION_UP -> if (longPressed) { longPressed = false; true } else false
            else -> false
        }
    }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) focusScale else 1f,
        androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 500f), label = "focusScale")
    Box(
        modifier
            .scale(scale)
            .clip(shape)
            .then(if (focused) Modifier.border(3.dp, Color.White, shape) else Modifier)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .then(keyLongPress)
            .then(
                if (onLongClick == null) Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
                else Modifier.combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick),
            ),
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
    watched: Boolean = false,
) {
    Column(modifier.width(width)) {
        val menu = LocalTitleMenu.current
        Focusable(onClick = onClick, onFocused = onFocused, onLongClick = menu?.let { m -> { m(title) } }, modifier = Modifier.width(width).height(width * 1.5f)) {
            Box(Modifier.fillMaxSize().background(SurfaceRaised)) {
                // Cards are small: TMDB's w342 loads ~2× faster than the stored w500.
                val poster = title.posterUrl?.let(com.ronimus.marquee.ArtworkWarmer::cardUrl)
                // Title underneath: visible while the poster loads (or if there is none), covered once it arrives.
                Text(
                    title.displayTitle, color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(8.dp), maxLines = 4, overflow = TextOverflow.Ellipsis,
                )
                if (poster != null) {
                    AsyncImage(model = poster, contentDescription = title.displayTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomStart))
                // Movies only: a show's episodes rarely share one release format.
                val badges = remember(title.id, (title as? com.ronimus.marquee.model.Movie)?.file?.path) {
                    (title as? com.ronimus.marquee.model.Movie)?.let { com.ronimus.marquee.data.MediaTags.posterBadges(it.file.fileName) }.orEmpty()
                }
                if (badges.isNotEmpty() && width >= 90.dp) {
                    Row(Modifier.align(Alignment.TopStart).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        badges.forEach { b ->
                            Text(
                                b, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black, maxLines = 1,
                                modifier = Modifier.background(Color(0xB3000000), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                val seen = LocalFirstSeen.current
                if (remember(title.id, seen, watched) { isNewTitle(title, seen, watched) }) {
                    Text(
                        "NEW", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black,
                        modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).background(Color(0xFFE50914), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (watched) {
                    Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).background(Accent, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                        Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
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
    // On TV, white is reserved for actual remote focus, not the default action.
    val isTv = LocalIsTv.current
    Focusable(onClick = onClick, shape = RoundedCornerShape(6.dp), focusScale = 1.04f, modifier = modifier) { focused ->
        val highlighted = focused || (primary && !isTv)
        Row(
            Modifier
                .background(if (highlighted) Color.White else Color(0x33FFFFFF))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fg = if (highlighted) Color.Black else Color.White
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

/**
 * Back / Home / Search / Settings strip shown on every screen except Home and the player.
 * On TV it's reached by pressing Up from the top of the page.
 */
@Composable
fun TopNav(vm: AppViewModel, title: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        NavIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back") { vm.back() }
        NavIcon(Icons.Filled.Home, "Home") { vm.goHome() }
        NavIcon(Icons.Filled.Search, "Search") { vm.openTop(Screen.Search) }
        NavIcon(Icons.Filled.Settings, "Settings") { vm.openTop(Screen.Settings) }
        if (title != null) {
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun NavIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Focusable(onClick = onClick, shape = RoundedCornerShape(24.dp), focusScale = 1.1f, modifier = Modifier.padding(end = 6.dp)) { focused ->
        Box(Modifier.size(44.dp).background(if (focused) Color.White else Color(0x66000000)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = if (focused) Color.Black else Color.White)
        }
    }
}

/** Microphone icon (Material "mic"); the core icon set doesn't include it. */
val MicIcon: ImageVector by lazy {
    ImageVector.Builder("Mic", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = androidx.compose.ui.graphics.vector.addPathNodes(
            "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
        ),
        fill = androidx.compose.ui.graphics.SolidColor(Color.White),
    ).build()
}


/**
 * A poster grid that keeps its scroll position in [memory] (kept in the view model), so coming
 * Back to the screen shows the same spot. Pair with [AppViewModel.HomeMemory.focusId] for the poster.
 */
@Composable
fun rememberRestoringGrid(memory: AppViewModel.HomeMemory): androidx.compose.foundation.lazy.grid.LazyGridState {
    val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(memory.listIndex, memory.listOffset)
    androidx.compose.runtime.DisposableEffect(state) {
        onDispose { memory.listIndex = state.firstVisibleItemIndex; memory.listOffset = state.firstVisibleItemScrollOffset }
    }
    return state
}

/**
 * A title's TMDB logo when there is one (and Settings → Library → Title logos is on), else [text].
 * The text shows until the logo has actually loaded, so there's never a blank gap.
 */
@Composable
fun TitleLogo(
    vm: AppViewModel, title: Title, maxWidth: Dp, maxHeight: Dp,
    onLogoShown: (Boolean) -> Unit = {}, text: @Composable () -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val logos by vm.logos.collectAsState()
    LaunchedEffect(title.id) { vm.requestLogo(title) }
    val url = logos[title.id]?.takeIf { it.isNotEmpty() && settings.titleLogos }
    if (url == null) { text(); LaunchedEffect(Unit) { onLogoShown(false) }; return }
    val context = androidx.compose.ui.platform.LocalContext.current
    val request = remember(url) { coil.request.ImageRequest.Builder(context).data(url).size(coil.size.Size.ORIGINAL).build() }
    val painter = coil.compose.rememberAsyncImagePainter(request)
    val shown = painter.state is coil.compose.AsyncImagePainter.State.Success
    LaunchedEffect(shown) { onLogoShown(shown) }
    if (shown) {
        androidx.compose.foundation.Image(
            painter, title.displayTitle, contentScale = ContentScale.Fit, alignment = Alignment.BottomStart,
            modifier = Modifier.sizeIn(maxWidth = maxWidth, maxHeight = maxHeight),
        )
    } else text()
}
