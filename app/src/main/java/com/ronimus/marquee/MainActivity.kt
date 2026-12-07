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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ronimus.marquee.player.PlayerChoice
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
import kotlinx.coroutines.launch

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

    private val externalPlayer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.onExternalResult(result.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.launches.collect { intent ->
                    try {
                        externalPlayer.launch(intent)
                    } catch (_: ActivityNotFoundException) {
                        vm.onExternalLaunchFailed()
                    }
                }
            }
        }

        setContent {
            MarqueeTheme {
                CompositionLocalProvider(LocalIsTv provides isTv) {
                    val stack by vm.backStack.collectAsState()
                    val prompt by vm.prompt.collectAsState()
                    val message by vm.message.collectAsState()

                    BackHandler(enabled = stack.size > 1 || (stack.last() as? Screen.Home)?.tab?.let { it != com.ronimus.marquee.data.HomeTab.HOME } == true) { vm.back() }

                    when (val screen = stack.last()) {
                        is Screen.Home -> HomeScreen(vm, screen.tab)
                        is Screen.Details -> DetailsScreen(vm, screen.titleId)
                        Screen.Search -> SearchScreen(vm)
                        Screen.Settings -> SettingsScreen(vm)
                        is Screen.Player -> PlayerScreen(vm, screen.request)
                    }

                    prompt?.let { p ->
                        val players = buildList {
                            if (p.includeBuiltIn) add(PlayerChoice.BUILT_IN)
                            addAll(vm.installedExternalPlayers())
                        }
                        AlertDialog(
                            onDismissRequest = { vm.dismissPrompt() },
                            title = { Text("Play with") },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    p.reason?.let { Text(it) }
                                    if (!p.includeBuiltIn && players.size == 1) {
                                        Text("Install VLC, MX Player or Just Player for files the built-in player can't handle.")
                                    }
                                    players.forEach { choice ->
                                        ActionButton(choice.label, null, { vm.start(p.request, choice, p.reason) })
                                    }
                                }
                            },
                            confirmButton = { TextButton(onClick = { vm.dismissPrompt() }) { Text("Cancel") } },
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
