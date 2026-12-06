package com.ronimus.marquee

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.ronimus.marquee.smb.SmbImageFetcher
import com.ronimus.marquee.data.LibraryRepository
import com.ronimus.marquee.data.SettingsStore
import com.ronimus.marquee.data.UserStateStore
import com.ronimus.marquee.smb.SmbPool
import com.ronimus.marquee.stream.LocalStreamServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Process-wide singletons. Small enough that a DI framework would be overhead. */
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app)
    val smb = SmbPool { host -> settings.credentialsFor(host) }
    val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    val library = LibraryRepository(app.filesDir, smb, settings, http)
    val userState = UserStateStore(app.filesDir, smb, settings, scope)
    val streamServer = LocalStreamServer(smb)
}

class MarqueeApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(SmbImageFetcher.Factory(container.smb)) }
        .crossfade(true)
        .build()
}
