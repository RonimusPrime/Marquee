package com.ronimus.marquee.ui

import com.ronimus.marquee.data.LibraryRepository.LeftoverKind as K
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ronimus.marquee.BuildConfig
import com.ronimus.marquee.data.FallbackMode
import com.ronimus.marquee.data.LibraryRepository
import com.ronimus.marquee.data.defaultPlayer
import com.ronimus.marquee.data.externalOption
import com.ronimus.marquee.data.ScanState
import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceKind
import com.ronimus.marquee.model.SourceType
import com.ronimus.marquee.player.ExternalPlayers
import com.ronimus.marquee.player.PlayerChoice
import com.ronimus.marquee.smb.DiscoveredNas
import com.ronimus.marquee.smb.NasDiscovery
import java.util.UUID

private sealed interface SettingsDialog {
    data class EditSource(val source: Source?) : SettingsDialog
    data object NasConnections : SettingsDialog
    data object TmdbKey : SettingsDialog
    data object OmdbKey : SettingsDialog
    data object DefaultPlayer : SettingsDialog
    data object ExternalPlayer : SettingsDialog
    data object Fallback : SettingsDialog
    data object Skip : SettingsDialog
    data object GithubToken : SettingsDialog
    data object BackupPassphrase : SettingsDialog
    data object OsKey : SettingsDialog
    data object OsUser : SettingsDialog
    data object OsPassword : SettingsDialog
    data object SubLangs : SettingsDialog
    data object TraktId : SettingsDialog
    data object TraktSecret : SettingsDialog
}

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val settings by vm.settings.collectAsState()
    val nfoUi by vm.nfoUi.collectAsState()
    val organizeUi by vm.organizeUi.collectAsState()
    val cleanupUi by vm.cleanupUi.collectAsState()
    var reviewing by remember { mutableStateOf(false) }
    var editingRows by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<com.ronimus.marquee.data.Profile?>(null) }
    var addingProfile by remember { mutableStateOf(false) }
    var settingPin by remember { mutableStateOf(false) }
    var pinMenu by remember { mutableStateOf(false) }
    var downloadsOpen by remember { mutableStateOf(false) }
    var choosingLocation by remember { mutableStateOf(false) }
    var pickingTv by remember { mutableStateOf(false) }
    var gapsOpen by remember { mutableStateOf(false) }
    var newEpsOpen by remember { mutableStateOf(false) }
    val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> if (uri != null) vm.setDownloadFolder(uri) }
    var qualityOpen by remember { mutableStateOf(false) }
    var intelligenceOpen by remember { mutableStateOf(false) }
    var trashOpen by remember { mutableStateOf(false) }
    var organizeChooser by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
    val syncError by vm.syncError.collectAsState()
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }
    var traktIdDraft by remember { mutableStateOf("") }
    val context = LocalContext.current
    val installed = remember { ExternalPlayers.installed(context) }
    val onTv = LocalIsTv.current
    // Settings opens on a list of sections; picking one shows just that section. Back returns to the list.
    var section by remember { mutableStateOf<String?>(null) }
    var lastSection by remember { mutableStateOf<String?>(null) }
    var lastSectionIndex by remember { mutableStateOf(2) }
    androidx.activity.compose.BackHandler(enabled = section != null) { section = null }

    // A different section is a different list. Reusing the root list's scroll anchor
    // can leave the initial focus target uncomposed, with no remote focus at all.
    key(section) {
    val first = remember { FocusRequester() }
    val initialIndex = if (section == null) lastSectionIndex else 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    var listHasFocus by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().background(Surface).statusBarsPadding()
            .onFocusChanged { listHasFocus = it.hasFocus }
            .focusGroup(),
        state = listState,
        contentPadding = if (LocalIsTv.current) PaddingValues(horizontal = TV_SAFE_H, vertical = TV_SAFE_V) else PaddingValues(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { TopNav(vm, section?.let { "Settings · $it" } ?: "Settings") }
        if (section != null) item(key = "all") {
            SettingRow("‹ All settings", "", Modifier.focusRequester(first)) { section = null }
        }
        if (section == null) item(key = "help") {
            SettingRow("Help", "How everything works, what the remote buttons do, and fixes for common problems") { vm.navigate(Screen.Help) }
        }
        with(SettingsGate(this, section, lastSection, first) { name, index ->
            lastSection = name
            lastSectionIndex = index
            section = name
        }) {

        section("NAS connections")
        item { SettingRow("Manage NAS connections", "Add, test, reconnect, replace or remove stored NAS logins") { dialog = SettingsDialog.NasConnections } }

        section("Media folders")
        settings.sources.forEachIndexed { i, src ->
            item(key = src.id) {
                SettingRow(
                    "${if (src.kind == SourceKind.TV) "TV" else "Movies"} — ${src.label}",
                    when {
                        src.type == SourceType.LOCAL -> "On this device"
                        src.username.isBlank() -> "Guest access"
                        else -> "Signed in as ${src.username}"
                    },
                ) { dialog = SettingsDialog.EditSource(src) }
            }
        }
        item {
            SettingRow("Add a folder", "An SMB share and folder holding movies or TV shows") { dialog = SettingsDialog.EditSource(null) }
        }

        section("Profiles")
        items(settings.allProfiles, key = { "profile:" + it.id }) { p ->
            val detail = listOfNotNull(
                if (p.id == settings.activeProfile) "In use" else null,
                if (p.kids) "Kids · up to ${p.kidsLevel}" else null,
                "Own progress, My List and collections",
            ).joinToString(" · ")
            SettingRow(p.name, detail) { editingProfile = p }
        }
        item { SettingRow("Add a profile", "Each person gets their own Continue Watching and My List. Kids profiles only see titles for their age.") { addingProfile = true } }
        item {
            SettingRow("Parental PIN", if (settings.pinHash.isBlank()) "Not set. Needed to leave a kids profile or open Settings in one." else "Set · change or remove") {
                if (settings.pinHash.isBlank()) settingPin = true else pinMenu = true
            }
        }
        if (settings.allProfiles.size > 1) item {
            SettingRow("Ask who's watching at start", if (settings.askProfileAtStart) "On" else "Off: Marquee opens in the last profile used") {
                vm.setAskProfileAtStart(!settings.askProfileAtStart)
            }
        }

        if (onTv) {
            section("Phones and tablets")
            item {
                SettingRow("LAN remote access", if (settings.lanRemoteEnabled) "On — trusted home network only; communication is not encrypted" else "Off — enable only when using a paired phone or tablet") {
                    vm.updateSettings { it.copy(lanRemoteEnabled = !it.lanRemoteEnabled) }
                }
            }
            item {
                val port by vm.tvRemotePort.collectAsState()
                val detail = when {
                    !settings.lanRemoteEnabled -> "LAN remote access is off. Enable it above to use a paired device."
                    port == null -> "Remote listener is not available. Try toggling LAN remote access."
                    else -> vm.tvAddress()?.let { "If discovery fails, type this TV's address: $it" }
                        ?: "This TV's network address isn't available."
                }
                SettingRow(
                    "Control from a phone or tablet",
                    "On the tablet: Settings → TV remote, or Play on TV on any film. " + detail,
                ) {}
            }
        }
        if (onTv) {
            section("TV home screen")
            item {
                SettingRow("Marquee row on the home screen", if (settings.homeChannel) "On: \"Marquee · Recently added\" with your 20 newest titles. Move or hide it with the home screen's own Customize channels." else "Off") {
                    vm.updateSettings { it.copy(homeChannel = !it.homeChannel) }
                }
            }
        }
        if (!onTv) {
            section("TV")
            item { SettingRow("TV remote", "Control Marquee on your TV from here. Pair once with a code shown on the TV.") { pickingTv = true } }
            section("Downloads")
            item {
                val offline by vm.offlineItems.collectAsState()
                SettingRow("Downloads on this device", "${offline.size} · ${formatSize(vm.offlineUsedBytes)} used · ${formatSize(vm.offlineFreeBytes)} free. Watch them away from home; remove them here.") { downloadsOpen = true }
            }
            item {
                SettingRow(
                    "Download location",
                    if (settings.downloadFolder.isEmpty()) "Marquee's private storage: hidden from other apps, removed if Marquee is uninstalled"
                    else "${settings.downloadFolderName}: visible to other apps, kept if Marquee is uninstalled",
                ) { choosingLocation = true }
            }
        }

        section("Library")
        item { SettingRow("NAS recycle bin", "Restore movies and associated files moved to Marquee trash") { trashOpen = true } }
        item { SettingRow("Library Intelligence Center", "Storage, media quality, missing metadata and library maintenance in one place") { intelligenceOpen = true } }
        item {
            SettingRow(
                "Spot new files on the NAS",
                if (settings.watchFolders) "On: while Marquee is open, files added to your folders show up about a minute and a half after copying finishes"
                else "Off: new files appear at the next rescan (every 6 hours, or press Rescan)",
            ) { vm.updateSettings { it.copy(watchFolders = !it.watchFolders) } }
        }
        item {
            SettingRow("TMDB API key", if (settings.tmdbKey.isBlank()) "Not set: no posters or descriptions" else "Set") { dialog = SettingsDialog.TmdbKey }
        }
        item {
            // Read scan progress here, inside this one row, so its updates don't redraw all of Settings.
            val scan by vm.scan.collectAsState()
            val status = when (val s = scan) {
                is ScanState.Scanning -> "${s.phase} — ${s.found}"
                is ScanState.Done -> if (s.warnings.isEmpty()) "Last scan finished cleanly" else s.warnings.joinToString("\n")
                ScanState.Idle -> "Scans automatically every 6 hours"
            }
            SettingRow("Rescan library", status) { vm.rescan() }
        }
        item {
            SettingRow(
                "Save matches to .nfo files",
                if (settings.writeNfo) "On — after each scan, confident matches are written next to the videos (Kodi/Jellyfin format)"
                else "Off — Fix Info still saves its match to an .nfo",
            ) { vm.updateSettings { it.copy(writeNfo = !it.writeNfo) } }
        }
        item {
            val status = when (val u = nfoUi) {
                is AppViewModel.NfoUi.Working -> if (u.total == 0) "Starting…" else "Writing ${u.done} of ${u.total}…"
                else -> "One pass over titles without an .nfo; doubtful matches are skipped and listed"
            }
            SettingRow("Write .nfo files now", status) { vm.writeAllNfos() }
        }
        item {
            SettingRow(
                "Organize library into folders",
                "Puts each title in its own folder (Title (Year), Show/Season 01), moves subtitles and artwork with it, and writes .nfo files. Shows a preview first.",
            ) { organizeChooser = vm.organizeFolders() }
        }
        item {
            val hiddenCount = settings.homeHidden.size
            SettingRow("Home rows", "Show, hide and reorder the rows on Home for ${settings.currentProfile.name}" + if (hiddenCount > 0) " · $hiddenCount hidden" else "") { editingRows = true }
        }
        item {
            SettingRow("Title logos", if (settings.titleLogos) "On: films and shows show their logo artwork instead of a plain title, where TMDB has one" else "Off: plain titles") {
                vm.updateSettings { it.copy(titleLogos = !it.titleLogos) }
            }
        }
        if (onTv) item {
            SettingRow("Moving banner", if (settings.movingBanner) "On: the picture at the top of Home drifts slowly" else "Off: the picture stays still") {
                vm.updateSettings { it.copy(movingBanner = !it.movingBanner) }
            }
        }
        item {
            SettingRow("Collections order", settings.collectionOrder.label) {
                val all = com.ronimus.marquee.data.CollectionOrder.entries
                vm.updateSettings { it.copy(collectionOrder = all[(all.indexOf(it.collectionOrder) + 1) % all.size]) }
            }
        }
        if (onTv) item {
            SettingRow("Side menu labels", if (settings.railLabels) "On: the side menu widens to show names when you move into it" else "Off: the side menu stays as icons only") {
                vm.updateSettings { it.copy(railLabels = !it.railLabels) }
            }
        }
        item {
            SettingRow("Screensaver", "Marquee can be your TV's screensaver, showing backdrops from your library. Opens the TV's screensaver settings: choose Marquee there.") {
                // Android TV keeps this under Device Preferences; some builds have no direct link.
                val opened = runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_DREAM_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (!opened) vm.showMessage("Open the TV's Settings → Device Preferences → Screen saver, and choose Marquee")
            }
        }
        item {
            SettingRow("Watch history", "Everything you've watched to the end, newest first, with the date. Remove anything you don't want counted.") { vm.navigate(Screen.History) }
        }
        item {
            SettingRow("Your stats", "Hours watched, films and episodes finished, favourite genres, actors and decades — this year, last year or all time") { vm.navigate(Screen.Stats) }
        }
        item {
            SettingRow("New episodes out", "Episodes aired in the last 4 months that aren't on the NAS yet, for every show you have") { newEpsOpen = true }
        }
        item {
            val st by vm.userState.collectAsState()
            val wantedCount = remember(st) { st.wanted.values.count { it.on } }
            SettingRow("Wanted list", if (wantedCount == 0) "Films and shows you want: add them from Search or Missing from collections" else "$wantedCount on the list") { vm.navigate(Screen.Wanted) }
        }
        item {
            SettingRow("Missing from collections", "Films in TMDB collections you own part of (e.g. the Alien films) that aren't in your library yet, and ones still to come") { gapsOpen = true }
        }
        item {
            SettingRow("Audio & subtitles check", "Foreign-language films with no subtitles in your languages (with Fetch), and films with stereo-only audio") { vm.checkTracks() }
        }
        item {
            SettingRow("Artwork check", "Films and shows with no poster, a poster that's really a film still, or no backdrop — each with a Fix button") { vm.checkArtwork() }
        }
        item {
            SettingRow("Quality & duplicates report", "Which films are 4K, 1080p or lower, which have more than one copy, and how much space each takes") { qualityOpen = true }
        }
        item {
            SettingRow("Review matches", "Titles whose match isn't certain: confirm the right ones in one click, fix the wrong ones. Organize skips them until then.") { reviewing = true }
        }
        item {
            SettingRow("Tidy leftover files", "Deletes Archos player files, .nfo files Marquee left where a video used to be and empty folders; moves stray subtitles beside their film. Shows everything first.") { vm.findLeftovers() }
        }
        item {
            val st by vm.auditStatus.collectAsState()
            SettingRow("Audit NAS folders", st ?: "Writes a report of every folder and file, with problems listed first, to .marquee on the NAS") { vm.writeAudit() }
        }

        section("Playback")
        if (onTv) item {
            SettingRow("Pause on audio output change", if (settings.pauseOnTvAudioRouteChange) "On — protects headphone users; HDMI refresh-rate changes may also pause playback" else "Off — avoid unexpected pauses during HDMI mode changes. Enable if using headphones.") {
                vm.updateSettings { it.copy(pauseOnTvAudioRouteChange = !it.pauseOnTvAudioRouteChange) }
            }
        }
        item { SettingRow("Playback Doctor warnings", if (settings.playbackDoctorWarnings) "On — show advisory diagnostic hints" else "Off — show statistics only; playback errors remain enabled") { vm.updateSettings { it.copy(playbackDoctorWarnings = !it.playbackDoctorWarnings) } } }
        item {
            SettingRow(
                "Surround sound",
                if (settings.audioOutput == "decode") "Always decode on this device (PCM). Use if your receiver has sound problems with Dolby/DTS."
                else "Send Dolby and DTS untouched to your receiver or TV when it supports them (bitstream); otherwise decode here. The player's Options show which is happening.",
            ) { vm.updateSettings { it.copy(audioOutput = if (it.audioOutput == "decode") "auto" else "decode") } }
        }
        item {
            val label = AUDIO_LANGS.firstOrNull { it.first == settings.audioLanguage }?.second ?: settings.audioLanguage
            SettingRow("Audio language", "$label  ·  press to change. Choices you make in the player are remembered per title.") {
                val i = AUDIO_LANGS.indexOfFirst { it.first == settings.audioLanguage }
                vm.updateSettings { it.copy(audioLanguage = AUDIO_LANGS[(i + 1).mod(AUDIO_LANGS.size)].first) }
            }
        }
        item { SubtitleModeRow(vm, settings.subtitleMode) }
        item { SettingRow("Default player", settings.defaultPlayer().label + "  ·  used every time you press Play") { dialog = SettingsDialog.DefaultPlayer } }
        item {
            val ok = ExternalPlayers.isAvailable(context, settings.externalPlayer)
            SettingRow("External player", settings.externalOption().label + (if (!ok) " (not installed)" else "") + "  ·  for \"Play in…\" and when the built-in player can't play a file") { dialog = SettingsDialog.ExternalPlayer }
        }
        item { SettingRow("When the built-in player can't play a file", settings.fallback.label) { dialog = SettingsDialog.Fallback } }
        item {
            SettingRow("Match the TV's refresh rate to the video", if (settings.matchFrameRate) "On — smooth 24p film without judder (the screen may blink once when playback starts)" else "Off") {
                vm.updateSettings { it.copy(matchFrameRate = !it.matchFrameRate) }
            }
        }
        item {
            SettingRow("Close button in the player", if (settings.showPlayerClose) "Shown with the controls (Back on the remote always exits)" else "Hidden — use Back or Options → Exit player") {
                vm.updateSettings { it.copy(showPlayerClose = !it.showPlayerClose) }
            }
        }
        item { SettingRow("Skip forward/back", "${settings.skipSeconds} seconds") { dialog = SettingsDialog.Skip } }
        item {
            SettingRow("Time left", if (settings.showTimeLeft) "On: the player shows \"1 h 12 min left · ends 10:47 PM\" with its controls, and time left while skipping" else "Off") {
                vm.updateSettings { it.copy(showTimeLeft = !it.showTimeLeft) }
            }
        }
        item {
            SettingRow("Skip intros automatically", if (settings.autoSkipIntro) "On: intros and recaps are skipped by themselves" else "Off: a Skip Intro / Skip Recap button appears instead") {
                vm.updateSettings { it.copy(autoSkipIntro = !it.autoSkipIntro) }
            }
        }
        item {
            SettingRow("Community skip times", if (settings.communitySkips) "On: intro, recap and credits times come from IntroDB (introdb.app) where you haven't marked your own" else "Off: only intros and credits you mark yourself") {
                vm.updateSettings { it.copy(communitySkips = !it.communitySkips) }
            }
        }
        item {
            SettingRow("Next film in a collection", if (settings.collectionAutoplay) "On: at the credits, Up Next counts down to the next film (Alien → Aliens)" else "Off: films stop at the end") {
                vm.updateSettings { it.copy(collectionAutoplay = !it.collectionAutoplay) }
            }
        }

        item {
            val state by vm.userState.collectAsState()
            val hidden = state.hidden.count { it.value.on }
            if (hidden > 0) SettingRow("Show hidden titles again", "$hidden hidden") { vm.unhideAll() }
        }

        section("Ratings")
        item {
            val scoreMap by vm.scores.collectAsState()
            val (done, total) = remember(scoreMap) { vm.scoreCoverage() }
            SettingRow(
                "OMDb API key (IMDb, Rotten Tomatoes, Metacritic)",
                if (vm.hasOmdbKey) "Set · scores looked up for $done of $total titles (the rest fill in over the next days)" else "Not set. Free at omdbapi.com → API Key (1,000 lookups a day), then enter it here.",
            ) { dialog = SettingsDialog.OmdbKey }
        }
        section("Subtitles")
        item { SubtitleModeRow(vm, settings.subtitleMode) }
        if (onTv) item {
            val prep by vm.prepStatus.collectAsState()
            SettingRow("Prepare subtitles in the background",
                if (settings.prepareSubtitles) "On: up to ${settings.prepareSubtitlesPerDay} a day while Marquee is open, newest films first" + (if (prep.isNotEmpty()) " · $prep" else "")
                else "Off: subtitles are fetched when you start a film") {
                vm.updateSettings { it.copy(prepareSubtitles = !it.prepareSubtitles) }
            }
        }
        if (onTv && settings.prepareSubtitles) item {
            SettingRow("Background subtitles per day", "${settings.prepareSubtitlesPerDay}  ·  press to change (2 are always left for films you start)") {
                val steps = listOf(3, 5, 10, 15, 20, 50)
                val i = steps.indexOf(settings.prepareSubtitlesPerDay)
                vm.updateSettings { it.copy(prepareSubtitlesPerDay = steps[(i + 1).mod(steps.size)]) }
            }
        }
        item {
            SettingRow("Fetch missing subtitles automatically",
                if (settings.autoSubtitles) "On: when a film's audio isn't in your subtitle languages and it has no subtitles in them, the best match is downloaded from OpenSubtitles and saved next to it" else "Off") {
                vm.updateSettings { it.copy(autoSubtitles = !it.autoSubtitles) }
            }
        }
        item {
            val builtIn = com.ronimus.marquee.BuildConfig.OPENSUBTITLES_API_KEY.isNotBlank()
            SettingRow(
                "OpenSubtitles API key",
                when {
                    builtIn -> "Built into this version of Marquee — just enter your username and password below"
                    vm.hasOpenSubtitles() -> "Set"
                    else -> "Needed for \"Download subtitles\" in the player. Free: opensubtitles.com → API consumers → New consumer"
                },
            ) {
                dialog = SettingsDialog.OsKey
            }
        }
        item { SettingRow("OpenSubtitles username", settings.openSubtitlesUser.ifBlank { "Not set — a free account raises the daily download limit" }) { dialog = SettingsDialog.OsUser } }
        item { SettingRow("OpenSubtitles password", if (vm.hasOpenSubtitlesPassword()) "Saved (encrypted)" else "Not set") { dialog = SettingsDialog.OsPassword } }
        item {
            val result by vm.subtitleTest.collectAsState()
            SettingRow("Test OpenSubtitles connection", result ?: "Runs a test search (and login, if an account is set)") { vm.testOpenSubtitles() }
        }
        item { SettingRow("Subtitle languages", settings.subtitleLanguages + "  ·  e.g. en or en,es") { dialog = SettingsDialog.SubLangs } }

        section("Trakt")
        item {
            val ts by vm.trakt.state.collectAsState()
            when (val t = ts) {
                com.ronimus.marquee.data.TraktState.NotConfigured -> SettingRow(
                    "Trakt app credentials",
                    "Add TRAKT_CLIENT_ID as a GitHub secret (TRAKT_CLIENT_SECRET too if your Trakt app has one), or enter them here",
                ) { dialog = SettingsDialog.TraktId }
                com.ronimus.marquee.data.TraktState.SignedOut -> SettingRow("Sign in to Trakt", "Scrobble what you watch, sync watched history and import your watchlist") { vm.traktSignIn() }
                is com.ronimus.marquee.data.TraktState.Activating -> SettingRow("Waiting for approval…", "Go to ${t.code.verificationUrl} and enter ${t.code.userCode}") { vm.trakt.cancelSignIn() }
                is com.ronimus.marquee.data.TraktState.SignedIn -> SettingRow("Signed in to Trakt" + if (t.username.isNotBlank()) " as ${t.username}" else "", "Select to sign out") { vm.trakt.signOut() }
            }
        }
        item {
            val ts by vm.trakt.state.collectAsState()
            if (ts is com.ronimus.marquee.data.TraktState.SignedIn) {
                val last by vm.trakt.lastSync.collectAsState()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingRow("Sync with Trakt now", last ?: "Also runs automatically every few hours") { vm.traktSyncNow() }
                    SettingRow("Scrobble playback", if (settings.traktScrobble) "On — Trakt shows what you're watching and marks it watched at the end" else "Off") {
                        vm.updateSettings { it.copy(traktScrobble = !it.traktScrobble) }
                    }
                    SettingRow("Sync watched history", if (settings.traktSyncWatched) "On — both directions" else "Off") {
                        vm.updateSettings { it.copy(traktSyncWatched = !it.traktSyncWatched) }
                    }
                    SettingRow("Import Trakt watchlist into My List", if (settings.traktImportWatchlist) "On" else "Off") {
                        vm.updateSettings { it.copy(traktImportWatchlist = !it.traktImportWatchlist) }
                    }
                }
            }
        }

        section("Sync")
        item {
            SettingRow(
                "Sync progress and My List through the NAS",
                (if (settings.syncViaNas) "On — stored in .marquee on your first share" else "Off") + (syncError?.let { "\nLast sync failed: $it" } ?: ""),
            ) { vm.updateSettings { it.copy(syncViaNas = !it.syncViaNas) } }
        }

        section("Backup")
        item {
            val last = vm.lastBackupMs()
            val ui by vm.backupUi.collectAsState()
            val status = when (val u = ui) {
                AppViewModel.BackupUi.Working -> "Working…"
                is AppViewModel.BackupUi.Failed -> "Failed: ${u.message}"
                else -> if (last == 0L) "Saves folders, logins, TMDB key, GitHub token, player choices and fixed matches to .marquee on your NAS"
                else "Last backup " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(last))
            }
            SettingRow("Back up settings to the NAS", status) { dialog = SettingsDialog.BackupPassphrase }
        }
        item {
            SettingRow("Automatic backup", if (settings.autoBackup) "On — encrypted; requires a backup passphrase" else "Off") {
                vm.updateSettings { it.copy(autoBackup = !it.autoBackup) }
            }
        }
        item {
            SettingRow(
                "Restore settings from the NAS",
                if (settings.sources.isEmpty()) "On a new device: add one NAS folder with its login first, then restore the rest" else "Replaces this device's settings with the backup",
            ) { vm.startRestore() }
        }

        section("Updates")
        item {
            val up by vm.update.collectAsState()
            val status = when (val u = up) {
                AppViewModel.UpdateState.Idle -> "Checks automatically when Marquee starts"
                AppViewModel.UpdateState.Checking -> "Checking…"
                AppViewModel.UpdateState.UpToDate -> "You're on the latest build (${BuildConfig.VERSION_NAME})"
                is AppViewModel.UpdateState.Available -> "${u.info.versionName} is available — select to install"
                is AppViewModel.UpdateState.Downloading -> "Downloading… ${(u.progress * 100).toInt()}%"
                is AppViewModel.UpdateState.Failed -> "Couldn't check: ${u.message}"
            }
            SettingRow("Check for updates", status) {
                when (val u = up) {
                    is AppViewModel.UpdateState.Available -> vm.installUpdate(u.info)
                    is AppViewModel.UpdateState.Downloading -> {}
                    else -> vm.checkForUpdates(manual = true)
                }
            }
        }
        item {
            SettingRow(
                "GitHub token",
                if (vm.hasGithubToken()) "Set (stored encrypted)" else "Optional for private repository access; public updates need no token.",
            ) { dialog = SettingsDialog.GithubToken }
        }

        section("About")
        item { SettingRow("Help", "How everything works and fixes for common problems") { vm.navigate(Screen.Help) } }
        item { SettingRow("What's new", "Changes in recent builds") { vm.showWhatsNew() } }
        item { SettingRow("Marquee ${BuildConfig.VERSION_NAME}", "Installed players: " + (installed.joinToString { it.label }.ifEmpty { "none" })) {} }
        }
    }
    LaunchedEffect(Unit) {
        // Scroll first so LazyColumn has actually composed the row that owns the requester.
        // Retry across layout frames rather than dropping the only focus request on failure.
        val target = if (section == null) initialIndex else 1
        listState.scrollToItem(initialIndex)
        repeat(8) {
            withFrameNanos { }
            if (listHasFocus) return@LaunchedEffect
            if (listState.layoutInfo.visibleItemsInfo.any { it.index == target }) {
                runCatching { first.requestFocus() }
            }
            kotlinx.coroutines.delay(50)
        }
    }
    }

    val traktState by vm.trakt.state.collectAsState()
    (traktState as? com.ronimus.marquee.data.TraktState.Activating)?.let { a ->
        AlertDialog(
            onDismissRequest = { vm.trakt.cancelSignIn() },
            title = { Text("Sign in to Trakt") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("On your phone or computer, go to", color = TextDim)
                    Text(a.code.verificationUrl, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
                    Text("and enter this code:", color = TextDim)
                    Text(a.code.userCode, fontSize = 40.sp, fontWeight = FontWeight.Black, color = Accent, modifier = Modifier.padding(top = 8.dp))
                    Text("This closes by itself once you approve.", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
                }
            },
            confirmButton = { TextButton(onClick = { vm.trakt.cancelSignIn() }) { Text("Cancel") } },
        )
    }

    (nfoUi as? AppViewModel.NfoUi.Done)?.let { d ->
        val r = d.report
        AlertDialog(
            onDismissRequest = { vm.dismissNfoReport() },
            title = { Text(".nfo files") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Written: ${r.written}   Already up to date: ${r.unchanged}   Skipped: ${r.skipped.size}   Failed: ${r.failed.size}")
                    if (r.failed.isNotEmpty()) {
                        Text("Failed (does the NAS account have write access?)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        r.failed.take(20).forEach { Text(it, color = TextDim, fontSize = 13.sp) }
                    }
                    if (r.skipped.isNotEmpty()) {
                        Text("Skipped — open these and use Fix Info to confirm the match:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        r.skipped.sorted().forEach { Text(it, color = TextDim, fontSize = 13.sp) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.dismissNfoReport() }) { Text("OK") } },
        )
    }

    OrganizeDialogs(vm, organizeUi)
    if (reviewing) ReviewMatchesDialog(vm) { reviewing = false }
    if (editingRows) HomeRowsDialog(vm) { editingRows = false }
    if (downloadsOpen) DownloadsDialog(vm) { downloadsOpen = false }
    if (gapsOpen) CollectionGapsDialog(vm) { gapsOpen = false }
    if (newEpsOpen) NewEpisodesDialog(vm) { newEpsOpen = false }
    if (pickingTv) TvPicker(vm, "TV remote", onReady = { d, _ -> vm.navigate(Screen.Remote(d)) }) { pickingTv = false }
    if (choosingLocation) ChoiceDialog(
        "Download location",
        listOf("Marquee's private storage", "Choose a folder…"),
        if (settings.downloadFolder.isEmpty()) "Marquee's private storage" else null, { it },
    ) { choice ->
        choosingLocation = false
        when (choice) {
            "Marquee's private storage" -> vm.setDownloadFolder(null)
            // Opens Android's folder picker: pick or create a folder (e.g. Movies, or one on an SD card), then "Use this folder".
            "Choose a folder…" -> folderPicker.launch(null)
        }
    }
    editingProfile?.let { p -> ProfileEditDialog(vm, p) { editingProfile = null } }
    if (addingProfile) AddProfileDialog(vm) { p -> addingProfile = false; editingProfile = p }
    if (settingPin) PinSetupDialog { pin -> settingPin = false; if (pin != null) { vm.setPin(pin); vm.showMessage("Parental PIN set") } }
    if (pinMenu) ChoiceDialog("Parental PIN", listOf("Change PIN", "Remove PIN"), null, { it }) { choice ->
        pinMenu = false
        when (choice) {
            "Change PIN" -> settingPin = true
            "Remove PIN" -> { vm.setPin(null); vm.showMessage("Parental PIN removed") }
        }
    }
    if (intelligenceOpen) LibraryIntelligenceDialog(vm, onClose = { intelligenceOpen = false },
        onQuality = { intelligenceOpen = false; qualityOpen = true },
        onCollections = { intelligenceOpen = false; gapsOpen = true },
        onMatches = { intelligenceOpen = false; reviewing = true })
    if (trashOpen) TrashDialog(vm) { trashOpen = false }
    if (qualityOpen) QualityReportDialog(vm) { qualityOpen = false }
    CleanupDialogs(vm, cleanupUi)
    organizeChooser?.let { folders ->
        AlertDialog(
            onDismissRequest = { organizeChooser = null },
            title = { Text("Organize which folder?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Try one small folder first. You'll see a preview before anything moves.", color = TextDim, fontSize = 13.sp)
                    folders.forEach { (name, count) ->
                        TextButton(onClick = { organizeChooser = null; vm.planOrganize(name) }) {
                            Text("${name.ifEmpty { "(top level of the share)" }}  —  $count titles")
                        }
                    }
                    TextButton(onClick = { organizeChooser = null; vm.planOrganize(null) }) {
                        Text("Everything  —  ${folders.sumOf { it.second }} titles")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { organizeChooser = null }) { Text("Cancel") } },
        )
    }

    val backupUi by vm.backupUi.collectAsState()
    when (val b = backupUi) {
        is AppViewModel.BackupUi.NeedPassphrase -> TextDialog("Backup passphrase", "This backup is encrypted. Enter the passphrase it was saved with.", "") { v ->
            if (v == null) vm.dismissBackupUi() else vm.unlockBackup(b.bytes, v)
        }
        is AppViewModel.BackupUi.ConfirmRestore -> AlertDialog(
            onDismissRequest = { vm.dismissBackupUi() },
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "From ${b.snapshot.fromDevice}, " +
                        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(b.snapshot.createdMs)) +
                        ": ${b.snapshot.settings.sources.size} folder(s), ${if (b.snapshot.settings.tmdbKey.isNotBlank()) "TMDB key, " else ""}" +
                        "${b.snapshot.secrets.size} saved login(s)/token(s), ${b.snapshot.overrides.size} fixed match(es). This device's settings will be replaced.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.applyRestore(b.snapshot, b.passphrase) }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { vm.dismissBackupUi() }) { Text("Cancel") } },
        )
        else -> {}
    }

    when (val d = dialog) {
        SettingsDialog.NasConnections -> NasConnectionsDialog(vm) { dialog = null }
        is SettingsDialog.EditSource -> SourceDialog(vm, d.source) { dialog = null }
        SettingsDialog.TmdbKey -> TextDialog("TMDB API key", "Free from themoviedb.org → Settings → API. A v3 key or a v4 read token both work.", settings.tmdbKey) { v ->
            if (v != null) { vm.updateSettings { it.copy(tmdbKey = v.trim()) }; vm.rescan() }
            dialog = null
        }
        SettingsDialog.DefaultPlayer -> {
            val options = remember { vm.playerOptions(includeBuiltIn = true, includeAsk = true) }
            ChoiceDialog("Default player", options, options.firstOrNull { it == settings.defaultPlayer() }, { it.label }) { v ->
                if (v != null) vm.updateSettings { it.copy(player = v.choice, playerApp = v.pkg, playerAppLabel = v.label) }
                dialog = null
            }
        }
        SettingsDialog.ExternalPlayer -> {
            val options = remember { vm.playerOptions(includeBuiltIn = false, includeAsk = false) }
            ChoiceDialog("External player", options, options.firstOrNull { it == settings.externalOption() }, { it.label }) { v ->
                if (v != null) vm.updateSettings { it.copy(externalPlayer = v.choice, externalApp = v.pkg, externalAppLabel = v.label) }
                dialog = null
            }
        }
        SettingsDialog.Fallback -> ChoiceDialog("When the built-in player can't play a file", FallbackMode.entries, settings.fallback, { it.label }) { v ->
            if (v != null) vm.updateSettings { it.copy(fallback = v) }; dialog = null
        }
        SettingsDialog.Skip -> ChoiceDialog("Skip forward/back", listOf(5, 10, 15, 30), settings.skipSeconds, { "$it seconds" }) { v ->
            if (v != null) vm.updateSettings { it.copy(skipSeconds = v) }; dialog = null
        }
        SettingsDialog.BackupPassphrase -> TextDialog(
            "Backup passphrase",
            "Encrypts the logins and keys in the backup. You'll need it to restore on another device. A non-blank passphrase is required to protect your credentials.",
            vm.backupPassphrase(),
        ) { v ->
            if (v != null) vm.backupNow(v)
            dialog = null
        }
        SettingsDialog.OmdbKey -> TextDialog("OMDb API key", "On omdbapi.com choose API Key, pick FREE, and use the key from the email (activate it with the link in that email first).", "") { v ->
            if (v != null) vm.setOmdbKey(v)
            dialog = null
        }
        SettingsDialog.OsKey -> TextDialog("OpenSubtitles API key", "On opensubtitles.com: sign in → API consumers → New consumer, then copy its API key.", "") { v ->
            if (!v.isNullOrBlank()) vm.setOpenSubtitlesKey(v); dialog = null
        }
        SettingsDialog.OsUser -> TextDialog("OpenSubtitles username", "Your opensubtitles.com username (leave blank to download anonymously).", settings.openSubtitlesUser) { v ->
            if (v != null) vm.updateSettings { it.copy(openSubtitlesUser = v.trim()) }; dialog = null
        }
        SettingsDialog.OsPassword -> TextDialog("OpenSubtitles password", "Stored encrypted on this device and included in encrypted backups.", "") { v ->
            if (!v.isNullOrEmpty()) vm.setOpenSubtitlesPassword(v); dialog = null
        }
        SettingsDialog.SubLangs -> TextDialog("Subtitle languages", "Two-letter codes, comma-separated, in order of preference (en, es, fr, de…).", settings.subtitleLanguages) { v ->
            if (v != null) vm.updateSettings { it.copy(subtitleLanguages = v.lowercase().replace(" ", "").ifBlank { "en" }) }; dialog = null
        }
        SettingsDialog.TraktId -> TextDialog("Trakt Client ID", "trakt.tv → Settings → Your API Apps → New Application (redirect URI: urn:ietf:wg:oauth:2.0:oob). Paste its Client ID.", "") { v ->
            if (!v.isNullOrBlank()) { traktIdDraft = v.trim(); dialog = SettingsDialog.TraktSecret } else dialog = null
        }
        SettingsDialog.TraktSecret -> TextDialog("Trakt Client Secret", "Paste the app's Client Secret. If Trakt says none was issued (PKCE apps), leave this empty and press OK.", "") { v ->
            if (v != null) vm.trakt.setClient(traktIdDraft, v.trim()) // null = cancelled; "" = no secret
            dialog = null
        }
        SettingsDialog.GithubToken -> TextDialog(
            "GitHub token",
            "Only needed for private repository access. Use a fine-grained token with Marquee Contents: Read-only. Save an empty value to remove the stored token.",
            "",
        ) { v ->
            if (v != null) vm.setGithubToken(v)
            dialog = null
        }
        null -> {}
    }
}

@Composable
private fun Header(text: String) =
    Text(text.uppercase(), color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))

@Composable
fun SettingRow(title: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, focusScale = 1.01f, modifier = modifier.fillMaxWidth()) { focused ->
        Column(Modifier.fillMaxWidth().background(if (focused) Color(0x33FFFFFF) else SurfaceRaised).padding(horizontal = 18.dp, vertical = 12.dp)) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (value.isNotEmpty()) Text(value, color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
fun <T> ChoiceDialog(title: String, options: List<T>, selected: T?, label: (T) -> String, onDone: (T?) -> Unit) {
    val first = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEachIndexed { i, o ->
                    Focusable(onClick = { onDone(o) }, focusScale = 1.02f, shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth().then(if (o == selected || (selected == null && i == 0)) Modifier.focusRequester(first) else Modifier)) { focused ->
                        Text(
                            (if (o == selected) "● " else "○ ") + label(o),
                            color = if (focused) Color.Black else Color.White,
                            modifier = Modifier.fillMaxWidth().background(if (focused) Color.White else Color.Transparent).padding(12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun TextDialog(title: String, help: String, initial: String, onDone: (String?) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = {
            Column {
                Text(help, color = TextDim, fontSize = 13.sp)
                OutlinedTextField(value, { value = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onDone(value) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}

@Composable
private fun SourceDialog(vm: AppViewModel, existing: Source?, onClose: () -> Unit) {
    val context = LocalContext.current
    // A new folder starts from the last NAS connection so its login is reused, not re-asked.
    val template = remember { existing ?: vm.lastSmbSource() }
    val registered = remember { if (template == null) vm.nasConnections().firstOrNull { vm.savedLoginFor(it.host) != null } else vm.savedLoginFor(template.host) }
    var host by remember { mutableStateOf(template?.host ?: registered?.host.orEmpty()) }
    var share by remember { mutableStateOf(existing?.share ?: "") }
    var path by remember { mutableStateOf(existing?.path ?: "") }
    var kind by remember { mutableStateOf(existing?.kind ?: SourceKind.MOVIES) }
    var user by remember { mutableStateOf(registered?.username ?: template?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf(registered?.domain ?: template?.domain.orEmpty()) }
    var discovering by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    var type by remember { mutableStateOf(existing?.type ?: SourceType.SMB) }
    val sourceId = remember { existing?.id ?: UUID.randomUUID().toString() }
    val picked by vm.pickedFolder.collectAsState()
    var treeUri by remember { mutableStateOf(existing?.treeUri ?: "") }
    var folderName by remember { mutableStateOf(existing?.displayName ?: "") }
    LaunchedEffect(picked) { picked?.let { (u, n) -> treeUri = u; folderName = n } }
    // Re-evaluated as host/user change: typing a host you already use picks up its saved login.
    val hadPassword = remember(host, user) { user.isNotBlank() && vm.hasPassword(host, user) }
    LaunchedEffect(host) {
        password = ""
        vm.savedLoginFor(host)?.let { user = it.username; domain = it.domain }
    }

    // "\\nas\share\Movies" pasted from Windows fills all three fields.
    fun applyUnc(text: String): Boolean {
        val parts = text.trim().replace('\\', '/').trimStart('/').removePrefix("smb://").split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return false
        host = parts[0]; share = parts[1]; path = parts.drop(2).joinToString("/")
        return true
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) "Add folder" else "Edit folder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionButton("Movies", null, { kind = SourceKind.MOVIES }, primary = kind == SourceKind.MOVIES)
                    ActionButton("TV shows", null, { kind = SourceKind.TV }, primary = kind == SourceKind.TV)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionButton("NAS (SMB)", null, { type = SourceType.SMB }, primary = type == SourceType.SMB)
                    ActionButton("This device / USB", null, { type = SourceType.LOCAL }, primary = type == SourceType.LOCAL)
                }
                if (type == SourceType.LOCAL) {
                    Text(if (treeUri.isBlank()) "Pick the folder that holds your ${if (kind == SourceKind.TV) "shows" else "movies"}." else "Folder: $folderName", color = TextDim, fontSize = 13.sp)
                    ActionButton(if (treeUri.isBlank()) "Choose folder…" else "Choose a different folder…", null, { vm.requestFolderPick() }, primary = treeUri.isBlank())
                    Text("Device folders can be scanned and played. Renaming, deleting and saving downloaded subtitles work on NAS folders only for now.", color = TextDim, fontSize = 12.sp)
                } else {
                OutlinedTextField(host, { if (!(it.contains('\\') || it.startsWith("smb://")) || !applyUnc(it)) host = it.trim() },
                    label = { Text("NAS address (IP, name, or \\\\nas\\share\\folder)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (!discovering) {
                    ActionButton("Find NAS on my network", null, { discovering = true })
                } else {
                    val found by remember { NasDiscovery(context).discover() }.collectAsState(initial = emptyList<DiscoveredNas>())
                    if (found.isEmpty()) Text("Searching… (NAS units that advertise SMB over Bonjour/mDNS appear here)", color = TextDim, fontSize = 13.sp)
                    found.forEach { nas -> ActionButton("${nas.name} — ${nas.host}", null, { host = nas.host; discovering = false }) }
                }
                if (existing == null) vm.nasConnections().filter { !it.host.equals(host, true) }.forEach { login ->
                    ActionButton("Use saved NAS: ${login.host}", null, { host = login.host; user = login.username; domain = login.domain; password = "" })
                }
                OutlinedTextField(user, { user = it.trim(); password = "" }, label = { Text("Username (blank for guest)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text(if (hadPassword) "Password (saved — leave blank to keep)" else "Password") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (user.isNotBlank() && !hadPassword && password.isEmpty()) Text("Enter the password for this NAS address. Saved passwords from another address are not reused.", color = TextDim, fontSize = 12.sp)
                if (vm.savedLoginFor(host) != null) Text("This login is shared by all media folders on this NAS.", color = TextDim, fontSize = 12.sp)
                if (existing != null && !existing.host.equals(host, true)) Text("To move every media folder to a new address, use Settings → NAS connections → Replace NAS address.", color = TextDim, fontSize = 12.sp)
                OutlinedTextField(domain, { domain = it.trim() }, label = { Text("Domain/workgroup (usually blank)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ActionButton(
                    if (share.isEmpty()) "Browse the NAS for the folder…" else "Browse… (${share}${if (path.isEmpty()) "" else "/$path"})",
                    null,
                    { if (host.isNotBlank()) browsing = true },
                    primary = host.isNotBlank(),
                )
                if (host.isBlank()) Text("Enter or find the NAS address first.", color = TextDim, fontSize = 12.sp)
                OutlinedTextField(share, { share = it.trim() }, label = { Text("Share name (e.g. video)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(path, { path = it.trim().replace('\\', '/').trim('/') }, label = { Text("Folder inside the share (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (existing != null) ActionButton("Remove this folder", null, { vm.deleteSource(existing.id); onClose() })
            }
        },
        confirmButton = {
            TextButton(enabled = if (type == SourceType.LOCAL) treeUri.isNotBlank() else com.ronimus.marquee.data.NasConnections.validHost(host) && share.isNotBlank() && '|' !in user && (user.isBlank() || hadPassword || password.isNotEmpty()), onClick = {
                if (type == SourceType.LOCAL) {
                    vm.saveSource(Source(sourceId, "local", sourceId, "", kind, type = SourceType.LOCAL, treeUri = treeUri, displayName = folderName), null)
                } else {
                    val src = Source(sourceId, host, share.trim('/'), path, kind, user, domain)
                    vm.saveSource(src, password.takeIf { it.isNotEmpty() || !hadPassword })
                }
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )

    if (browsing) {
        FolderBrowserDialog(
            host = host,
            credentials = vm.browserCredentials(host, user, password, domain),
            startShare = share,
            startPath = path,
            onPick = { s, p -> share = s; path = p; browsing = false },
            onDismiss = { browsing = false },
        )
    }
}

@Composable
private fun ListBlock(heading: String, lines: List<String>, limit: Int = 400) {
    if (lines.isEmpty()) return
    Text(heading, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
    lines.take(limit).forEach { Text(it, color = TextDim, fontSize = 13.sp) }
    if (lines.size > limit) Text("…and ${lines.size - limit} more", color = TextDim, fontSize = 13.sp)
}

@Composable
private fun OrganizeDialogs(vm: AppViewModel, ui: AppViewModel.OrganizeUi) {
    when (ui) {
        AppViewModel.OrganizeUi.Idle -> {}
        is AppViewModel.OrganizeUi.Planning -> ProgressDialog("Planning…", ui.done, ui.total, "Checking ${ui.done} of ${ui.total}", "Nothing is moved yet.")
        is AppViewModel.OrganizeUi.Preview -> AlertDialog(
            onDismissRequest = { vm.dismissOrganize() },
            title = { Text("Organize library") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 640.dp)) {
                    Text("To move: ${ui.items.size}   Already organized: ${ui.alreadyOrganized.size}   Skipped: ${ui.skipped.size}" +
                        if (ui.errors.isNotEmpty()) "   Problems: ${ui.errors.size}" else "")
                    Text("Nothing is overwritten. If a title fails, its own moves are undone and the rest carry on. .nfo files are written for every title moved or already organized.",
                        color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    ListBlock("Will move", ui.items.map { "${it.label}\n   ${it.from}  →  ${it.to}" })
                    if (ui.unsure.isNotEmpty()) {
                        // Confirm the ones whose match is right, then Plan again to include them.
                        var confirmed by remember(ui) { mutableStateOf(setOf<String>()) }
                        Text("Skipped — match not certain", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                        Text("Check each: if the match is right, Confirm it, then choose Plan again. Wrong ones: fix them with Fix Info on the film's page.", color = TextDim, fontSize = 12.sp)
                        ui.unsure.take(150).forEach { u ->
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(u.fileName, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text(u.matchedAs?.let { "→ $it" } ?: "→ no match yet (use Fix Info)", color = TextDim, fontSize = 12.sp)
                                }
                                if (u.matchedAs != null) {
                                    if (u.titleId in confirmed) Text("✓ Confirmed", color = Color(0xFF81C784), fontSize = 13.sp)
                                    else TextButton(onClick = { vm.confirmUnsure(u.titleId); confirmed = confirmed + u.titleId }) { Text("Confirm") }
                                }
                            }
                        }
                        if (confirmed.isNotEmpty()) TextButton(onClick = { vm.dismissOrganize(); vm.replanOrganize() }) { Text("Plan again with ${confirmed.size} confirmed") }
                    }
                    ListBlock("Can't plan", ui.errors)
                }
            },
            confirmButton = {
                TextButton(enabled = ui.items.isNotEmpty() || ui.alreadyOrganized.isNotEmpty(), onClick = { vm.runOrganize(ui) }) {
                    Text(if (ui.items.isEmpty()) "Write .nfo files" else "Organize ${ui.items.size}")
                }
            },
            dismissButton = { TextButton(onClick = { vm.dismissOrganize() }) { Text("Cancel") } },
        )
        is AppViewModel.OrganizeUi.Running -> ProgressDialog("Organizing…", ui.done, ui.total, "${ui.done} of ${ui.total}: ${ui.current}",
            "Stop finishes the current title, then halts.", onStop = { vm.stopOrganize() })
        is AppViewModel.OrganizeUi.Done -> AlertDialog(
            onDismissRequest = { vm.dismissOrganize() },
            title = { Text(if (ui.stopped) "Stopped" else "Done") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 640.dp)) {
                    Text("Moved: ${ui.moved}   .nfo files written: ${ui.nfoWritten}   Failed: ${ui.failed.size}   Skipped: ${ui.skipped.size}")
                    ListBlock("Failed (files left as they were)", ui.failed)
                    ListBlock("Skipped", ui.skipped.sorted())
                }
            },
            confirmButton = { TextButton(onClick = { vm.dismissOrganize() }) { Text("OK") } },
        )
    }
}

@Composable
private fun CleanupDialogs(vm: AppViewModel, ui: AppViewModel.CleanupUi) {
    when (ui) {
        AppViewModel.CleanupUi.Idle -> {}
        is AppViewModel.CleanupUi.Finding -> ProgressDialog("Looking…", 0, 0, "Checked ${ui.seen} files", "Nothing is deleted yet.")
        is AppViewModel.CleanupUi.Confirm -> {
            val by = ui.items.groupBy { it.kind }
            val actionable = ui.items.filter { it.kind != K.UNPLACED }
            AlertDialog(
                onDismissRequest = { vm.dismissCleanup() },
                title = { Text(if (actionable.isEmpty()) "Nothing to tidy" else "Tidy ${actionable.size} leftovers?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 680.dp)) {
                        fun n(k: K) = by[k]?.size ?: 0
                        Text("To move beside their film: ${n(K.STRAY_SUBTITLE) + n(K.STRAY_ARTWORK)}   " +
                            "Duplicate copies: ${n(K.DUPLICATE)}   Junk files: ${n(K.JUNK)}   Archos files: ${n(K.ARCHOS)}   " +
                            "Old .nfo files Marquee wrote: ${n(K.ORPHAN_NFO)}   Empty folders: ${n(K.EMPTY_FOLDER)}" +
                            if (n(K.UNPLACED) > 0) "   Left alone: ${n(K.UNPLACED)}" else "")
                        Text("Videos are never touched. Subtitles and artwork are only moved, or deleted when an identical copy is already beside the film (checked byte for byte just before). Each item is checked again right before it's changed. Deleting can't be undone.",
                            color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        ListBlock("Subtitles moved to their film", by[K.STRAY_SUBTITLE].orEmpty().map { "${it.path}\n   →  ${it.target}" }, limit = 200)
                        ListBlock("Artwork moved to their film", by[K.STRAY_ARTWORK].orEmpty().map { "${it.path}\n   →  ${it.target}" }, limit = 200)
                        ListBlock("Duplicates deleted (the same file is already beside the film)", by[K.DUPLICATE].orEmpty().map { it.path }, limit = 200)
                        ListBlock("Junk files deleted (Thumbs.db, desktop.ini, .sfv …)", by[K.JUNK].orEmpty().map { it.path }, limit = 200)
                        ListBlock("Archos player files deleted", by[K.ARCHOS].orEmpty().take(40).map { it.path }, limit = 40)
                        ListBlock("Old .nfo files", by[K.ORPHAN_NFO].orEmpty().map { it.path }, limit = 200)
                        ListBlock("Empty folders", by[K.EMPTY_FOLDER].orEmpty().map { it.path }, limit = 200)
                        ListBlock("Left alone — delete or move these yourself if you don't need them", by[K.UNPLACED].orEmpty().map { "${it.path}\n   (${it.target})" }, limit = 200)
                    }
                },
                confirmButton = { if (actionable.isNotEmpty()) TextButton(onClick = { vm.deleteLeftovers(actionable) }) { Text("Tidy ${actionable.size}") } },
                dismissButton = { TextButton(onClick = { vm.dismissCleanup() }) { Text("Cancel") } },
            )
        }
        is AppViewModel.CleanupUi.Deleting -> ProgressDialog("Deleting…", ui.done, ui.total, "${ui.done} of ${ui.total}", null)
        is AppViewModel.CleanupUi.Done -> AlertDialog(
            onDismissRequest = { vm.dismissCleanup() },
            title = { Text("Done") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 640.dp)) {
                    Text("Done: ${ui.deleted}. Failed: ${ui.failed.size}.")
                    ListBlock("Failed (does the NAS account have write access?)", ui.failed)
                }
            },
            confirmButton = { TextButton(onClick = { vm.dismissCleanup() }) { Text("OK") } },
        )
    }
}

/**
 * Fixed-size progress window: the status line is one line, cut with "…", so long file names don't
 * resize the dialog. total == 0 shows an indeterminate bar.
 */
@Composable
private fun ProgressDialog(title: String, done: Int, total: Int, status: String, note: String?, onStop: (() -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (total > 0) androidx.compose.material3.LinearProgressIndicator(
                    progress = { (done.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
                ) else androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(status, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                Text(note ?: " ", color = TextDim, fontSize = 13.sp, maxLines = 2, minLines = 2)
            }
        },
        confirmButton = { if (onStop != null) TextButton(onClick = onStop) { Text("Stop") } },
    )
}

/** Audio languages offered in Settings (ISO 639-1 codes Media3 matches against). */
private val AUDIO_LANGS = listOf(
    "" to "File's default", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
    "pt" to "Portuguese", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese",
)


/** What each section holds, for the list Settings opens on. */
private val SECTION_HINTS = mapOf(
    "NAS connections" to "Saved NAS logins, connection tests and IP address changes",
    "Media folders" to "NAS shares and local folders Marquee reads",
    "Profiles" to "Who's watching, kids profiles, parental PIN",
    "Phones and tablets" to "Controlling this TV from a tablet",
    "TV home screen" to "The Marquee row on the Shield home screen",
    "TV" to "Pair with your TV to use this as a remote",
    "Downloads" to "Copies on this device and where they're kept",
    "Library" to "Scanning, Home rows, organizing, reports, Wanted list, stats",
    "Playback" to "Players, surround sound, frame rate, skipping, next film",
    "Ratings" to "IMDb, Rotten Tomatoes and Metacritic scores",
    "Subtitles" to "OpenSubtitles, languages, style, automatic downloads",
    "Trakt" to "Sign in, sync and scrobbling",
    "Sync" to "Sharing progress between devices through the NAS",
    "Backup" to "Save and restore Marquee's settings",
    "Updates" to "New versions of Marquee",
    "About" to "Version and installed players",
)

/**
 * Runs the Settings list's items but only shows the open section's; with no section open it shows
 * one row per section instead. Sections are marked by [section] calls in the list.
 */
private class SettingsGate(
    private val real: androidx.compose.foundation.lazy.LazyListScope,
    private val open: String?,
    private val focusOn: String?,
    private val first: FocusRequester,
    private val onOpen: (String, Int) -> Unit,
) : androidx.compose.foundation.lazy.LazyListScope by real {
    private var current: String? = null
    private var listed = 0

    fun section(name: String) {
        current = name
        if (open == null) {
            val focus = name == focusOn || (focusOn == null && listed == 0)
            val index = listed + 2 // TopNav and Help precede the section rows.
            listed++
            val requester = first
            val open = onOpen
            real.item(key = "section:$name") {
                SettingRow(name, SECTION_HINTS[name] ?: "", if (focus) Modifier.focusRequester(requester) else Modifier) { open(name, index) }
            }
        } else if (open == name) real.item(key = "header:$name") { Header(name) }
    }

    private val visible: Boolean get() = open != null && current == open

    override fun item(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) {
        if (visible) real.item(key, contentType, content)
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable androidx.compose.foundation.lazy.LazyItemScope.(index: Int) -> Unit,
    ) {
        if (visible) real.items(count, key, contentType, itemContent)
    }
}


/** Results of Settings → Library → Artwork check. */
@Composable
fun ArtworkCheckDialog(vm: AppViewModel) {
    val ui by vm.artwork.collectAsState()
    val u = ui ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.closeArtwork() },
        title = { Text("Artwork check") },
        text = {
            when (u) {
                is AppViewModel.ArtworkUi.Checking -> Text("Checking ${u.done} of ${u.total}…", color = TextDim)
                is AppViewModel.ArtworkUi.Done -> {
                    val r = u.report
                    Column(Modifier.heightIn(max = 460.dp).widthIn(max = 680.dp).verticalScroll(rememberScrollState())) {
                        if (r.noPoster.isEmpty() && r.suspect.isEmpty() && r.noBackdrop.isEmpty()) Text("Every title has a poster and a backdrop, and none looks wrong.")
                        else Text("Fix opens the title's page with Fix Info / Change artwork ready. When TMDB has no backdrop for a title, From the video lets you pick a moment from the film instead.", color = TextDim, fontSize = 12.sp)
                        @Composable fun block(name: String, list: List<AppViewModel.ArtIssue>) {
                            if (list.isEmpty()) return
                            Text("$name (${list.size})", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                            list.forEach { i ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(i.label, fontSize = 14.sp)
                                        if (i.why.isNotEmpty()) Text(i.why, color = TextDim, fontSize = 12.sp)
                                    }
                                    if (list === r.noBackdrop) TextButton(onClick = { vm.pickBackdropFrame(i.titleId) }) { Text("From the video") }
                                    TextButton(onClick = { vm.closeArtwork(); vm.openDetailsFor(i.titleId, "fix") }) { Text("Fix") }
                                }
                            }
                        }
                        if (r.suspect.isNotEmpty()) TextButton(onClick = { vm.useTmdbPostersForSuspects() }) { Text("Use the TMDB poster for all ${r.suspect.size} below") }
                        block("Poster looks wrong", r.suspect)
                        block("No poster", r.noPoster)
                        block("No backdrop", r.noBackdrop)
                    }
                }
            }
        },
        confirmButton = {
            if (u is AppViewModel.ArtworkUi.Done) Row {
                TextButton(onClick = { vm.saveArtworkReport() }) { Text("Save to NAS") }
                if (Printing.available(ctx)) TextButton(onClick = { Printing.printText(ctx, "Artwork check", u.report.text()) }) { Text("Print") }
                TextButton(onClick = { vm.closeArtwork() }) { Text("Done") }
            }
        },
        dismissButton = { if (u is AppViewModel.ArtworkUi.Checking) TextButton(onClick = { vm.closeArtwork() }) { Text("Cancel") } },
    )
}


/** Results of Settings → Library → Audio & subtitles check. */
@Composable
fun TracksCheckDialog(vm: AppViewModel) {
    val ui by vm.tracksUi.collectAsState()
    val u = ui ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.closeTracks() },
        title = { Text("Audio & subtitles check") },
        text = {
            when (u) {
                is AppViewModel.TracksUi.Checking -> Text("Reading ${u.done} of ${u.total}… (only each file's header)", color = TextDim)
                is AppViewModel.TracksUi.Done -> {
                    val r = u.report
                    var fetched by remember { mutableStateOf(setOf<String>()) }
                    Column(Modifier.heightIn(max = 460.dp).widthIn(max = 700.dp).verticalScroll(rememberScrollState())) {
                        Text("${r.checked} MKV films checked" + (if (r.notMkv > 0) "; ${r.notMkv} other files (MP4, AVI…) can't be checked this way" else "") +
                            (if (r.unreadable > 0) "; ${r.unreadable} couldn't be read" else "") + ".", color = TextDim, fontSize = 12.sp)
                        Text("Foreign language, no subtitles in your languages (${r.needSubs.size})", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                        if (r.needSubs.isNotEmpty()) Text("Fetch downloads the best match from OpenSubtitles and saves it next to the film (counts toward your daily OpenSubtitles downloads).", color = TextDim, fontSize = 12.sp)
                        r.needSubs.forEach { i ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(i.label, fontSize = 14.sp); Text(i.detail, color = TextDim, fontSize = 12.sp) }
                                if (i.fileKey in fetched) Text("Asked", color = TextDim, fontSize = 12.sp)
                                else TextButton(onClick = { vm.fetchSubtitlesFor(i); fetched = fetched + i.fileKey }) { Text("Fetch") }
                            }
                        }
                        Text("Stereo or mono audio only (${r.stereo.size})", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                        if (r.stereo.isNotEmpty()) Text("Nothing for your surround system in these — candidates for a better copy.", color = TextDim, fontSize = 12.sp)
                        r.stereo.forEach { i -> Text("${i.label} — ${i.detail}", fontSize = 13.sp) }
                    }
                }
            }
        },
        confirmButton = {
            if (u is AppViewModel.TracksUi.Done) Row {
                TextButton(onClick = { vm.saveTracksReport() }) { Text("Save to NAS") }
                if (Printing.available(ctx)) TextButton(onClick = { Printing.printText(ctx, "Audio & subtitles check", u.report.text()) }) { Text("Print") }
                TextButton(onClick = { vm.closeTracks() }) { Text("Done") }
            }
        },
        dismissButton = { if (u is AppViewModel.TracksUi.Checking) TextButton(onClick = { vm.closeTracks() }) { Text("Cancel") } },
    )
}


/** Subtitles on or off by default, for every film (a choice made in the player is still kept per title). */
@Composable
private fun SubtitleModeRow(vm: AppViewModel, mode: String) {
    val modes = listOf(
        "OFF" to "Off",
        "FORCED" to "Only for foreign dialogue",
        "ALWAYS" to "Always on, for every film — fetched from OpenSubtitles when a film has none (needs \"Fetch missing subtitles automatically\")",
    )
    val cur = modes.firstOrNull { it.first == mode } ?: modes[1]
    SettingRow("Subtitles by default", "${cur.second}  ·  press to change") {
        val i = modes.indexOf(cur)
        vm.updateSettings { it.copy(subtitleMode = modes[(i + 1) % modes.size].first) }
    }
}
