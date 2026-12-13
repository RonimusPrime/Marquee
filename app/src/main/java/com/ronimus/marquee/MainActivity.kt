@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ronimus.marquee

import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ronimus.marquee.player.PlayerScreen
import com.ronimus.marquee.ui.ActionButton
import com.ronimus.marquee.ui.AppViewModel
import com.ronimus.marquee.ui.DetailsScreen
import com.ronimus.marquee.ui.HomeScreen
import com.ronimus.marquee.ui.LocalIsTv
import com.ronimus.marquee.ui.MarqueeTheme
import com.ronimus.marquee.ui.Screen
import com.ronimus.marquee.ui.SearchScreen
import com.ronimus.marquee.ui.SettingsScreen
import com.ronimus.marquee.ui.ScanBanner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    /** Set by the player screen to see D-pad keys before the PlayerView consumes them. */
    var keyInterceptor: ((KeyEvent) -> Boolean)? = null

    /** True while the built-in player is on screen; enables picture-in-picture on phones. */
    var playerActive: Boolean = false
        set(value) {
            field = value
            updatePipParams()
        }

    var inPip by mutableStateOf(false)
        private set

    private val isTv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private val voiceSearch = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.onVoiceResult(result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listenInApp() else launchSystemVoice()
    }

    private var recognizer: android.speech.SpeechRecognizer? = null

    private fun recognizerIntent() = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say a title, actor's movie, genre or year")
        .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)

    /** Fallback: the system's voice screen (used if in-app listening isn't possible). */
    private fun launchSystemVoice() {
        try { voiceSearch.launch(recognizerIntent()) } catch (_: ActivityNotFoundException) { vm.showMessage("Voice input isn't available on this device") }
    }

    /**
     * Listens inside Marquee: words appear in the search as they're recognised and the search runs on
     * them, with no second mic screen. On Android TV the system voice screen often never handed its
     * text back, which is why "Speak" seemed to do nothing.
     */
    private fun listenInApp() {
        if (recognizer != null) { recognizer?.stopListening(); return } // pressing Speak again stops
        val r = try { android.speech.SpeechRecognizer.createSpeechRecognizer(this) } catch (_: Exception) { null }
            ?: return launchSystemVoice()
        recognizer = r
        fun finish() { r.destroy(); if (recognizer === r) recognizer = null; vm.setVoiceListening(false) }
        var heardSpeech = false
        var retries = 0
        val intent = recognizerIntent()
            .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Longer pauses before it decides you've finished. Google's recognizer may ignore these,
            // so a silent start is also retried below.
            .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 4000L)
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { vm.setVoiceListening(true) }
            override fun onBeginningOfSpeech() { heardSpeech = true }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partial: Bundle?) {
                partial?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { vm.onVoiceResult(it) }
            }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { vm.onVoiceResult(it) }
                finish()
            }
            override fun onError(error: Int) {
                // Nothing said yet: keep listening (about 15 s in all) instead of giving up after ~5 s.
                val silentStart = !heardSpeech && (error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == android.speech.SpeechRecognizer.ERROR_NO_MATCH)
                if (silentStart && retries < 2 && recognizer === r) {
                    retries++
                    runCatching { r.cancel(); r.startListening(intent) }.onSuccess { return }
                }
                finish()
                when (error) {
                    android.speech.SpeechRecognizer.ERROR_NO_MATCH, android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        vm.showMessage("Didn't catch that — press Speak and try again")
                    android.speech.SpeechRecognizer.ERROR_CLIENT -> {} // stopped by the user
                    else -> launchSystemVoice()
                }
            }
        })
        try {
            r.startListening(intent)
        } catch (_: Exception) { finish(); launchSystemVoice() }
    }

    override fun onStop() {
        super.onStop()
        recognizer?.destroy(); recognizer = null; vm.setVoiceListening(false)
    }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> vm.onFolderPicked(uri) }

    private val externalPlayer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.onExternalResult(result.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The TV listens for a paired phone or tablet ("Play on TV", remote control).
        val remote = (application as MarqueeApp).container.remote
        if (isTv) remote.startServer()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                remote.visible = true
                // While Marquee is on screen, the NAS tells it about new files (rescan follows on its own).
                launch {
                    val container = (application as MarqueeApp).container
                    try {
                        container.settings.settings
                            .map { s -> if (s.watchFolders) s.sources else emptyList() }
                            .distinctUntilChanged()
                            .collect { container.watcher.watch(it) }
                    } finally {
                        container.watcher.stopAll()
                    }
                }
                launch { vm.monitorNas() }
                launch {
                    try {
                        remote.commands.collect { cmd ->
                            if (cmd is com.ronimus.marquee.data.RemoteLink.Command.Start) vm.playFromRemote(cmd.play)
                            if (cmd is com.ronimus.marquee.data.RemoteLink.Command.Remote && cmd.control.action == "search") vm.searchFromRemote(cmd.control.text)
                        }
                    } finally {
                        remote.visible = false
                    }
                }
                launch {
                    vm.voiceRequests.collect {
                        when {
                            !android.speech.SpeechRecognizer.isRecognitionAvailable(this@MainActivity) -> launchSystemVoice()
                            androidx.core.content.ContextCompat.checkSelfPermission(this@MainActivity, android.Manifest.permission.RECORD_AUDIO) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED -> listenInApp()
                            else -> micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
                launch {
                    vm.folderPickRequests.collect {
                        try {
                            folderPicker.launch(null)
                        } catch (_: ActivityNotFoundException) {
                            vm.showMessage("This device has no folder picker. On Android TV, use a NAS folder, or a file-manager app that provides one.")
                        }
                    }
                }
                vm.launches.collect { intent ->
                    try {
                        externalPlayer.launch(intent)
                    } catch (_: ActivityNotFoundException) {
                        vm.onExternalLaunchFailed()
                    }
                }
            }
        }

        if (savedInstanceState == null) handleDeepLink(intent)

        setContent {
            MarqueeTheme {
                val firstSeen by vm.firstSeen.collectAsState()
                CompositionLocalProvider(
                    LocalIsTv provides isTv,
                    com.ronimus.marquee.ui.LocalFirstSeen provides firstSeen,
                    com.ronimus.marquee.ui.LocalTitleMenu provides vm::openTitleMenu,
                    androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides
                        (if (isTv) com.ronimus.marquee.ui.SmoothBringIntoView else androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current),
                ) {
                    val stack by vm.backStack.collectAsState()
                    val prompt by vm.prompt.collectAsState()
                    val versionPrompt by vm.versionPrompt.collectAsState()
                    val userState by vm.userState.collectAsState()
                    versionPrompt?.let { vp ->
                        val first = remember { androidx.compose.ui.focus.FocusRequester() }
                        AlertDialog(
                            onDismissRequest = { vm.dismissVersionPrompt() },
                            title = { Text("Which version?") },
                            text = {
                                var labels by remember(vp.movie) { mutableStateOf(vp.movie.allFiles.map { vm.cachedVersionLabel(it) }) }
                                LaunchedEffect(vp.movie) {
                                    labels = vm.versionLabels(vp.movie)
                                }
                                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    vp.movie.allFiles.forEachIndexed { i, f ->
                                        val tags = (vm.cachedProbedTags(f) ?: com.ronimus.marquee.data.MediaTags.parse(f.fileName)).take(5).joinToString(" · ")
                                        val gb = "%.1f GiB".format(f.size / 1_073_741_824.0)
                                        val progress = userState.progress[f.key]
                                        val note = when {
                                            vp.fromStart -> "Start from beginning"
                                            progress?.inProgress == true -> "Resume · ${(progress.fraction * 100).toInt()}% watched"
                                            progress?.watched == true -> "Play again · watched"
                                            else -> "Play from beginning"
                                        }
                                        com.ronimus.marquee.ui.SettingRow(
                                            labels.getOrElse(i) { vm.cachedVersionLabel(f) },
                                            listOf(tags, gb, note, f.fileName).filter { it.isNotBlank() }.joinToString(" · "),
                                            modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                                        ) { vm.play(vp.movie, fromStart = vp.fromStart, option = vp.option, version = f) }
                                    }
                                    // Request focus inside the dialog's own composition, once its window is attached.
                                    LaunchedEffect(vp) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
                                }
                            },
                            confirmButton = {},
                            dismissButton = { TextButton(onClick = { vm.dismissVersionPrompt() }) { Text("Cancel") } },
                        )
                    }
                    val message by vm.message.collectAsState()

                    // Back at the top level asks before leaving, so a stray press doesn't close Marquee.
                    var confirmExit by remember { mutableStateOf(false) }
                    BackHandler { if (!vm.back()) confirmExit = true }
                    if (confirmExit) {
                        AlertDialog(
                            onDismissRequest = { confirmExit = false },
                            title = { Text("Exit Marquee?") },
                            confirmButton = { TextButton(onClick = { confirmExit = false; finish() }) { Text("Exit") } },
                            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Stay") } },
                        )
                    }

                    Box(Modifier.fillMaxSize()) {
                        // Home stays composed underneath the screens opened from it, so Back is instant instead of
                        // rebuilding every row, poster and the hero. It's dropped only while the player runs.
                        val top = stack.last()
                        val homeIndex = stack.indexOfLast { it is Screen.Home }
                        if (homeIndex >= 0 && top !is Screen.Player) {
                            KeptHome(vm, (stack[homeIndex] as Screen.Home).tab, covered = homeIndex != stack.lastIndex)
                        }
                        if (top !is Screen.Home) Box(Modifier.fillMaxSize().background(com.ronimus.marquee.ui.Surface)) { when (val screen = top) {
                            is Screen.Home -> Unit
                            is Screen.Details -> DetailsScreen(vm, screen.titleId)
                            Screen.Search -> SearchScreen(vm)
                            Screen.Settings -> if (vm.settingsLocked()) com.ronimus.marquee.ui.SettingsPinGate(vm) else SettingsScreen(vm)
                            is Screen.Collection -> com.ronimus.marquee.ui.CollectionScreen(vm, screen.id)
                            is Screen.Person -> com.ronimus.marquee.ui.PersonScreen(vm, screen.id, screen.name)
                            is Screen.Remote -> com.ronimus.marquee.ui.RemoteScreen(vm, screen.device)
                            Screen.Stats -> com.ronimus.marquee.ui.StatsScreen(vm)
                            Screen.History -> com.ronimus.marquee.ui.HistoryScreen(vm)
                            Screen.Wanted -> com.ronimus.marquee.ui.WantedScreen(vm)
                            Screen.Help -> com.ronimus.marquee.ui.HelpScreen(vm)
                            // Keyed so a new request (next film in a marathon) gets a fresh player, not the old one.
                            is Screen.Player -> androidx.compose.runtime.key(screen.request) { PlayerScreen(vm, screen.request) }
                        } }
                        if (stack.last() !is Screen.Player) ScanBanner(vm)
                    }
                    // TV: a phone or tablet is pairing; show the code to type in there.
                    val pairPrompt by (application as MarqueeApp).container.remote.pairPrompt.collectAsState()
                    pairPrompt?.let { p ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = {},
                            title = { androidx.compose.material3.Text("Pair ${p.from}") },
                            text = {
                                androidx.compose.foundation.layout.Column {
                                    androidx.compose.material3.Text("Type this code on ${p.from}:")
                                    androidx.compose.material3.Text(p.code, fontSize = 56.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
                                        letterSpacing = 12.sp, modifier = androidx.compose.ui.Modifier.padding(vertical = 12.dp))
                                    androidx.compose.material3.Text("It can then start films here and work as a remote. Valid for 2 minutes.", fontSize = 13.sp)
                                }
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = { (application as MarqueeApp).container.remote.cancelPairing() }) {
                                    androidx.compose.material3.Text("Cancel")
                                }
                            },
                        )
                    }
                    val shareFix by vm.shareFix.collectAsState()
                    shareFix?.let { fix ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { vm.dismissShareFix() },
                            title = { androidx.compose.material3.Text("Share \"${fix.source.share}\" not found") },
                            text = {
                                androidx.compose.material3.Text(
                                    "The NAS at ${fix.source.host} no longer has a share called \"${fix.source.share}\"; it was probably renamed. " +
                                        if (fix.choices.isEmpty()) "Open Settings → Media folders and choose the share again." else "Pick its new name: your progress and My List move with it.",
                                )
                            },
                            confirmButton = {
                                androidx.compose.foundation.layout.Row {
                                    fix.choices.take(3).forEach { name ->
                                        androidx.compose.material3.TextButton(onClick = { vm.fixShare(fix, name) }) { androidx.compose.material3.Text("Use \"$name\"") }
                                    }
                                }
                            },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.dismissShareFix() }) { androidx.compose.material3.Text("Not now") } },
                        )
                    }
                    val news by vm.whatsNew.collectAsState()
                    if (news.isNotEmpty() && stack.last() !is Screen.Player) AlertDialog(
                        onDismissRequest = { vm.closeWhatsNew() },
                        title = { androidx.compose.material3.Text("What's new in Marquee") },
                        text = {
                            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                                news.forEach { e ->
                                    item { androidx.compose.material3.Text("Build ${e.build}", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
                                    e.lines.forEach { l -> item { androidx.compose.material3.Text("• $l", modifier = Modifier.padding(top = 2.dp)) } }
                                }
                            }
                        },
                        confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.closeWhatsNew() }) { androidx.compose.material3.Text("OK") } },
                    )
                    val tidy by vm.tidyPrompt.collectAsState()
                    tidy?.let { t ->
                        if (stack.last() !is Screen.Player) AlertDialog(
                            onDismissRequest = { vm.dismissTidy() },
                            title = { androidx.compose.material3.Text(if (t.labels.size == 1) "New on the NAS: tidy it up?" else "${t.labels.size} new titles: tidy them up?") },
                            text = {
                                androidx.compose.material3.Text(
                                    t.labels.take(5).joinToString("\n") + (if (t.labels.size > 5) "\n…and ${t.labels.size - 5} more" else "") +
                                        "\n\n" + (if (t.labels.size == 1) "Its file isn't" else "Their files aren't") +
                                        " named and foldered like the rest of your library. Review shows exactly what would be renamed and moved; nothing changes until you confirm.",
                                )
                            },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.reviewTidy() }) { androidx.compose.material3.Text("Review & organize") } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.dismissTidy() }) { androidx.compose.material3.Text("Leave as is") } },
                        )
                    }
                    com.ronimus.marquee.ui.ArtworkCheckDialog(vm)
                    com.ronimus.marquee.ui.TracksCheckDialog(vm)
                    val deleteReq by vm.deleteRequest.collectAsState()
                    deleteReq?.let { m -> com.ronimus.marquee.ui.DeleteMovieDialog(vm, m) { vm.closeDelete() } }
                    val titleMenu by vm.titleMenu.collectAsState()
                    titleMenu?.let { t -> com.ronimus.marquee.ui.TitleMenu(vm, t) }
                    val picking by vm.profilePicker.collectAsState()
                    if (picking && stack.last() !is Screen.Player) com.ronimus.marquee.ui.ProfilePickerDialog(vm)
                    if (stack.last() !is Screen.Player) com.ronimus.marquee.ui.FramePickDialog(vm)

                    prompt?.let { p ->
                        val players = remember(p) { vm.playerOptions(includeBuiltIn = p.includeBuiltIn, includeAsk = false) }
                        var always by remember(p) { mutableStateOf(false) }
                        AlertDialog(
                            onDismissRequest = { vm.dismissPrompt() },
                            title = { Text("Play with") },
                            text = {
                                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    p.reason?.let { Text(it) }
                                    if (!p.includeBuiltIn && players.size <= 1) {
                                        Text("Install VLC, MX Player or Just Player for files the built-in player can't handle.")
                                    }
                                    // Only offer "always" when the user chose to be asked, not on a decode-failure fallback.
                                    if (p.includeBuiltIn) {
                                        ActionButton(if (always) "☑ Always use the player I pick" else "☐ Always use the player I pick", null, { always = !always })
                                    }
                                    players.forEach { option ->
                                        ActionButton(option.label, null, { vm.start(p.request, option, p.reason, remember = always) })
                                    }
                                }
                            },
                            confirmButton = { TextButton(onClick = { vm.dismissPrompt() }) { Text("Cancel") } },
                        )
                    }

                    val updateOffer by vm.updatePrompt.collectAsState()
                    updateOffer?.let { info ->
                        AlertDialog(
                            onDismissRequest = { vm.updatePrompt.value = null },
                            title = { Text("Update available") },
                            text = { Text("Marquee ${info.versionName} is ready. Install it now? Your settings and progress are kept.") },
                            confirmButton = { TextButton(onClick = { vm.installUpdate(info) }) { Text("Install") } },
                            dismissButton = { TextButton(onClick = { vm.updatePrompt.value = null }) { Text("Later") } },
                        )
                    }

                    var crash by remember { mutableStateOf(readCrash()) }
                    crash?.let { text ->
                        AlertDialog(
                            onDismissRequest = {},
                            title = { Text(if (text.startsWith("Froze") || text.startsWith("Stopped")) "Marquee stopped responding last time" else "Marquee crashed last time") },
                            text = {
                                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                    Text("Use “Save to NAS”, then send Claude .marquee/last-problem.txt (or take a photo).", fontSize = 13.sp)
                                    Text(text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 13.sp)
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { java.io.File(filesDir, MarqueeApp.CRASH_FILE).delete(); crash = null }) { Text("Dismiss") }
                            },
                            dismissButton = {
                                TextButton(onClick = { vm.saveProblemReport(java.io.File(filesDir, MarqueeApp.CRASH_FILE).readText()) }) { Text("Save to NAS") }
                            },
                        )
                    }

                    LaunchedEffect(message) {
                        message?.let {
                            Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show()
                            vm.showMessage(null)
                        }
                    }
                }
            }
        }
    }

    /** Top of the saved trace: the exception and the frames that matter. */
    private fun readCrash(): String? {
        val f = java.io.File(filesDir, MarqueeApp.CRASH_FILE)
        if (!f.exists()) return null
        val lines = f.readLines()
        val causedBy = lines.indexOfLast { it.startsWith("Caused by") }
        val head = lines.take(30)
        val cause = if (causedBy > 30) listOf("…") + lines.drop(causedBy).take(15) else emptyList()
        return (head + cause).joinToString("\n")
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: android.content.Intent?) {
        // Voice: "Play Aliens on Marquee" (MEDIA_PLAY_FROM_SEARCH) and system search (SEARCH).
        when (intent?.action) {
            android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, android.content.Intent.ACTION_SEARCH -> {
                val q = intent.getStringExtra(android.app.SearchManager.QUERY).orEmpty()
                vm.voiceRequest(q, play = intent.action == android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                intent.action = null
                return
            }
        }
        val data = intent?.data ?: return
        if (data.scheme == "marquee" && data.host in setOf("play", "details", "home")) {
            when (data.host) {
                "play" -> vm.openFromLauncher(data)
                "details" -> vm.openDetailsFromLauncher(data)
                else -> vm.goHome()
            }
            intent.data = null // don't replay on configuration changes
        }
    }

    override fun onStart() {
        super.onStart()
        vm.onForeground()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyInterceptor?.invoke(event) == true || super.dispatchKeyEvent(event)

    private fun updatePipParams() {
        if (isTv || Build.VERSION.SDK_INT < 26) return
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(playerActive)
        setPictureInPictureParams(builder.build())
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isTv && playerActive && Build.VERSION.SDK_INT in 26..30) {
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }
}

/**
 * Home kept alive under other screens. While covered it isn't drawn and focus can't wander into it
 * from the screen on top; uncovered, focus goes back to the poster that was focused before.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@androidx.compose.runtime.Composable
private fun KeptHome(vm: AppViewModel, tab: com.ronimus.marquee.data.HomeTab, covered: Boolean) {
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val homeFocus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    var hasFocus by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var wasCovered by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(covered) }
    androidx.compose.runtime.LaunchedEffect(covered) {
        if (covered) {
            // The screen on top normally takes focus itself; if it didn't, don't leave it on a hidden poster.
            kotlinx.coroutines.delay(150)
            if (hasFocus) focusManager.clearFocus(force = true)
        } else if (wasCovered) {
            kotlinx.coroutines.delay(30)
            runCatching { homeFocus.requestFocus() }
        }
        wasCovered = covered
    }
    Box(
        Modifier.fillMaxSize()
            .drawWithContent { if (!covered) drawContent() }
            .focusProperties { if (covered) enter = { androidx.compose.ui.focus.FocusRequester.Cancel } }
            .focusGroup(),
    ) {
        Box(
            Modifier.fillMaxSize()
                .onFocusChanged { hasFocus = it.hasFocus }
                .focusRequester(homeFocus)
                // Plain restorer: build 148 made a failed restore cancel instead of falling back, which also
                // cancelled the first focus into Home, so the remote did nothing (looked frozen).
                .focusRestorer()
                .focusGroup(),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(com.ronimus.marquee.ui.LocalHomeCovered provides covered) { HomeScreen(vm, tab) }
        }
    }
}
