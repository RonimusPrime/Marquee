package com.ronimus.marquee.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.ronimus.marquee.model.Source
import com.ronimus.marquee.player.PlayerChoice
import com.ronimus.marquee.smb.SmbCredentials
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What to do when the built-in player can't decode a file's audio or video. */
enum class FallbackMode(val label: String) { ASK("Ask"), AUTO("Switch to my external player automatically") }

@Serializable
data class AppSettings(
    val sources: List<Source> = emptyList(),
    val nasConnections: List<NasConnection> = emptyList(),
    val tmdbKey: String = "",
    val player: PlayerChoice = PlayerChoice.BUILT_IN,
    /** Package + label when [player] is APP. */
    val playerApp: String = "",
    val playerAppLabel: String = "",
    /** External player used for "Play in…" and for fallback when [player] is built-in. */
    val externalPlayer: PlayerChoice = PlayerChoice.VLC,
    val externalApp: String = "",
    val externalAppLabel: String = "",
    val fallback: FallbackMode = FallbackMode.ASK,
    val syncViaNas: Boolean = true,
    val skipSeconds: Int = 10,
    /** At the end of a film in a collection (Alien → Aliens), count down to the next one. */
    val collectionAutoplay: Boolean = true,
    /** TV: a "Marquee · Recently added" row on the Android TV home screen. */
    val homeChannel: Boolean = true,
    /** Foreign-language audio with no subtitles in your languages: fetch the best match from OpenSubtitles. */
    val autoSubtitles: Boolean = true,
    /** Fetch missing subtitles for the library in the background, a few a day (TV only). */
    val prepareSubtitles: Boolean = false,
    val prepareSubtitlesPerDay: Int = 5,
    /** Jump past a season's marked intro by itself instead of showing Skip Intro. */
    val autoSkipIntro: Boolean = false,
    /** Look up intro, recap and credits times from IntroDB (introdb.app) when you haven't marked them. */
    val communitySkips: Boolean = true,
    /** Player: "1 h 12 min left · ends 10:47 PM" with the controls, and "left from here" while scrubbing. */
    val showTimeLeft: Boolean = true,
    val playbackDoctorWarnings: Boolean = true,
    /** TV: the side menu widens with labels when focus enters it; off keeps it icons-only. */
    val railLabels: Boolean = true,
    /** Show TMDB title logos instead of plain titles on the Home banner and film pages. */
    val titleLogos: Boolean = true,
    /** TV: the Home banner's backdrop drifts slowly. */
    val movingBanner: Boolean = true,
    val collectionOrder: CollectionOrder = CollectionOrder.YOURS_FIRST,
    val viewMode: ViewMode = ViewMode.ROWS,
    val sortOrder: SortOrder = SortOrder.ADDED,
    val watchFilter: WatchFilter = WatchFilter.ALL,
    /** Show the on-screen "Close" button in the player (Back/Stop always exit). */
    val showPlayerClose: Boolean = true,
    /** Re-save the configuration backup on the NAS whenever settings change. */
    val autoBackup: Boolean = false,
    /** OpenSubtitles: languages (comma-separated ISO 639-1) and account username; key/password are secrets. */
    val subtitleLanguages: String = "en",
    val openSubtitlesUser: String = "",
    val traktScrobble: Boolean = true,
    /** Switch the TV's refresh rate to match the video (24p etc.). */
    val matchFrameRate: Boolean = true,
    /** Optional TV headphone-disconnection protection; HDMI renegotiation can also trigger it. */
    val pauseOnTvAudioRouteChange: Boolean = false,
    /** Preferred audio language (ISO code), "" = the file's default track. */
    val audioLanguage: String = "",
    /** OFF, FORCED (only when the dialogue is in another language) or ALWAYS (in the first subtitle language). */
    val subtitleMode: String = "FORCED",
    val nightMode: Boolean = false,
    /** Save confident matches as .nfo files next to the videos after each scan (NAS folders only). */
    val writeNfo: Boolean = false,
    val traktSyncWatched: Boolean = true,
    val traktImportWatchlist: Boolean = true,
    /** Home rows by name in the user's order (empty = Home's own order), and rows they've hidden. */
    val homeRowOrder: List<String> = emptyList(),
    val homeHiddenRows: List<String> = emptyList(),
    /** Home row layouts of the other profiles (the main profile uses the two fields above). */
    val profileHomeRows: Map<String, HomeRowsSetting> = emptyMap(),
    /** Rule-based Home rows the user made (shared by this device's profiles; kids still see only their titles). */
    val customRows: List<CustomRow> = emptyList(),
    /** Folder (document tree URI) new downloads go to; "" = Marquee's private storage. And its display name. */
    /** "auto": Dolby/DTS sent untouched to a receiver that supports it (bitstream); "decode": always decoded here to PCM. */
    val audioOutput: String = "auto",
    /** Rescan soon after files are added to, moved in or removed from the NAS folders (SMB change notifications). */
    val watchFolders: Boolean = true,
    /** Subtitle look, remembered between videos: size index, text colour, edge, height, and whether the file's own styling wins. */
    val subtitleSize: Int = 1,
    val subtitleColor: String = "white",
    val subtitleEdge: String = "outline",
    val subtitlePosition: Int = 0,
    val subtitleUseFileStyles: Boolean = true,
    val downloadFolder: String = "",
    /** This device's id for pairing; hashes of tokens given to paired phones/tablets (TV side); tokens for paired TVs by TV id (phone/tablet side). */
    val deviceId: String = "",
    val remoteTokenHashes: List<String> = emptyList(),
    val remotePairings: Map<String, String> = emptyMap(),
    /** LAN remote access is opt-in; paired credentials survive temporary disabling. */
    val lanRemoteEnabled: Boolean = false,
    val downloadFolderName: String = "",
    /** Extra profiles (the main one is implicit), the one in use, and the main profile's name. */
    val profiles: List<Profile> = emptyList(),
    val activeProfile: String = Profile.MAIN,
    val mainProfileName: String = "Main",
    /** Show "Who's watching?" when Marquee starts (only when there's more than one profile). */
    val askProfileAtStart: Boolean = true,
    /** Versioned salted PIN verifier (legacy SHA-256 migrates on successful entry). ("" = none). Needed to leave a kids profile or open Settings in one. */
    val pinHash: String = "",
) {
    val allProfiles: List<Profile> get() = listOf(Profile(Profile.MAIN, mainProfileName)) + profiles
    val currentProfile: Profile get() = allProfiles.firstOrNull { it.id == activeProfile } ?: allProfiles.first()

    /** The current profile's Home rows; a profile that hasn't arranged its own starts from the main one's. */
    val homeOrder: List<String> get() =
        if (activeProfile == Profile.MAIN) homeRowOrder else profileHomeRows[activeProfile]?.order ?: homeRowOrder
    val homeHidden: List<String> get() =
        if (activeProfile == Profile.MAIN) homeHiddenRows else profileHomeRows[activeProfile]?.hidden ?: homeHiddenRows
}

/**
 * Settings in SharedPreferences as one JSON blob, exposed as a StateFlow. NAS passwords are
 * stored separately, AES-GCM encrypted with a key held in the Android Keystore.
 */
fun AppSettings.defaultPlayer() = com.ronimus.marquee.player.PlayerOption(player, playerApp, if (player == PlayerChoice.APP) playerAppLabel else player.label)
fun AppSettings.externalOption() = com.ronimus.marquee.player.PlayerOption(externalPlayer, externalApp, if (externalPlayer == PlayerChoice.APP) externalAppLabel else externalPlayer.label)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secrets = SecretBox(context.getSharedPreferences("secrets", Context.MODE_PRIVATE))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    val current: AppSettings get() = _settings.value

    private fun load(): AppSettings = prefs.getString(KEY, null)
        ?.let { runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
        ?: AppSettings()

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val previous = _settings.value
        val next = transform(previous)
        if (next == previous) return
        prefs.edit().putString(KEY, json.encodeToString(AppSettings.serializer(), next)).apply()
        _settings.value = next
    }

    fun setPassword(host: String, username: String, password: String) =
        secrets.put(secretKey(host, username), password)

    var githubToken: String
        get() = secrets.get("github_token").orEmpty()
        set(value) = secrets.put("github_token", value.trim())

    /** Passphrase used for NAS config backups; empty = backups are not encrypted. */
    var backupPassphrase: String
        get() = secrets.get(BACKUP_PASSPHRASE).orEmpty()
        set(value) = secrets.put(BACKUP_PASSPHRASE, value)

    /** The user's own key if they entered one, else the key built into this APK (may be empty). */
    var openSubtitlesKey: String
        get() = secrets.get("os_api_key").orEmpty().ifBlank { com.ronimus.marquee.BuildConfig.OPENSUBTITLES_API_KEY }
        set(value) = secrets.put("os_api_key", value.trim())

    /** OMDb key for IMDb / Rotten Tomatoes / Metacritic scores: the user's own, else the one built in (may be empty). */
    var omdbKey: String
        get() = secrets.get("omdb_api_key").orEmpty().ifBlank { com.ronimus.marquee.BuildConfig.OMDB_API_KEY }
        set(value) = secrets.put("omdb_api_key", value.trim())

    var openSubtitlesPassword: String
        get() = secrets.get("os_password").orEmpty()
        set(value) = secrets.put("os_password", value)

    fun secret(name: String): String = secrets.get(name).orEmpty()
    fun setSecret(name: String, value: String) = secrets.put(name, value)

    var lastTraktSyncMs: Long
        get() = prefs.getLong("last_trakt_sync_ms", 0L)
        set(value) { prefs.edit().putLong("last_trakt_sync_ms", value).apply() }

    var lastBackupMs: Long
        get() = prefs.getLong("last_backup_ms", 0L)
        set(value) { prefs.edit().putLong("last_backup_ms", value).apply() }

    /** Secrets that belong in a backup (not the backup passphrase itself). */
    fun exportSecrets(): Map<String, String> = secrets.all().filterKeys { it != BACKUP_PASSPHRASE }

    fun importSecrets(values: Map<String, String>) = values.forEach { (k, v) -> if (k != BACKUP_PASSPHRASE) secrets.put(k, v) }

    /** Replaces settings wholesale (restore). */
    fun replace(settings: AppSettings) = update { settings }

    fun password(host: String, username: String): String? = secrets.get(secretKey(host, username))

    fun hasPassword(host: String, username: String): Boolean = secrets.get(secretKey(host, username)) != null

    fun nasConnections(): List<NasConnection> = NasConnections.visible(current, secrets.keys())

    @Synchronized
    fun removeNasConnection(host: String) {
        update { NasConnections.remove(it, host) }
        val prefix = "${NasConnections.key(host)}|"
        secrets.removeMatching { it.startsWith(prefix) }
    }

    /** Explicit NAS logins or the legacy folder login for a host. */
    fun credentialsFor(host: String): SmbCredentials {
        val login = NasConnections.configured(current).firstOrNull { NasConnections.key(it.host) == NasConnections.key(host) }
            ?: return SmbCredentials.GUEST
        if (login.username.isBlank()) return SmbCredentials.GUEST
        return SmbCredentials(login.username, password(login.host, login.username).orEmpty(), login.domain)
    }

    private fun secretKey(host: String, username: String) = "${NasConnections.key(host)}|${username.lowercase()}"

    companion object {
        private const val KEY = "app_settings_v2"
        private const val BACKUP_PASSPHRASE = "backup_passphrase"
    }
}

class SecretBox(private val prefs: android.content.SharedPreferences) {
    private val alias = "marquee_secrets"

    // Every Keystore call is an IPC to a system-wide service. Settings checks several secrets on each
    // redraw and SMB asks for passwords per connection, so decrypt each secret once and remember it.
    private var cachedKey: SecretKey? = null
    private val plain = HashMap<String, String?>()

    private fun key(): SecretKey = cachedKey ?: loadKey().also { cachedKey = it }

    private fun loadKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    @Synchronized
    fun put(name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val blob = cipher.iv + ct
        prefs.edit().putString(name, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
        plain[name] = value
    }

    @Synchronized
    fun keys(): Set<String> = prefs.all.keys.toSet()

    @Synchronized
    fun removeMatching(predicate: (String) -> Boolean) {
        val names = prefs.all.keys.filter(predicate)
        val editor = prefs.edit()
        names.forEach { name -> editor.remove(name); plain.remove(name) }
        editor.apply()
    }

    /** All stored secrets, decrypted; entries that can't be decrypted are skipped. */
    @Synchronized
    fun all(): Map<String, String> = prefs.all.keys.mapNotNull { k -> get(k)?.let { k to it } }.toMap()

    @Synchronized
    fun get(name: String): String? {
        if (plain.containsKey(name)) return plain[name]
        return decrypt(name).also { plain[name] = it }
    }

    private fun decrypt(name: String): String? {
        val blob = prefs.getString(name, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, 12))
            String(cipher.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
        } catch (_: Exception) {
            // Keystore key lost (e.g. restored backup on a new device): the user re-enters the password.
            null
        }
    }
}

@Serializable
data class HomeRowsSetting(val order: List<String> = emptyList(), val hidden: List<String> = emptyList())
