package ai.antigem

import android.app.Application
import android.content.Context
import ai.antigem.data.adb.AdbConnectManager
import ai.antigem.data.updater.PluginUpdateCheckWorker
import ai.antigem.data.updater.UpdateCheckWorker
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class AntiGemApplication : Application(), coil.ImageLoaderFactory, androidx.work.Configuration.Provider {
    /**
     * WorkManager sets itself up from this on its first use (its startup provider entry is removed in the manifest).
     * Android sometimes creates the app without running the startup providers first (seen when it started the
     * process only for the Automation accessibility service), and then the update-check scheduling in [onCreate]
     * crashed with "WorkManager is not initialized properly".
     */
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().build()

    /**
     * Images that live on the bridge (a server's files, attachments) need the security header, which Coil's
     * default client does not send. Only requests to the bridge address get it.
     */
    override fun newImageLoader(): coil.ImageLoader {
        val client = okhttp3.OkHttpClient.Builder().proxySelector(ai.antigem.data.remote.core.LocalDirectProxySelector)
            .addInterceptor { chain ->
                val req = chain.request()
                val bridge = ai.antigem.data.preferences.AuthPreferences.currentBridgeHttpUrl.toHttpUrlOrNull()
                val sameServer = bridge != null && req.url.host == bridge.host && req.url.port == bridge.port
                chain.proceed(
                    if (sameServer) req.newBuilder()
                        .header(ai.antigem.data.preferences.AuthPreferences.currentFramedHeader, "true")
                        .apply { ai.antigem.data.preferences.AuthPreferences.edgeHeader()?.let { (n, v) -> header(n, v) } }
                        .build()
                    else req
                )
            }
            .build()
        return coil.ImageLoader.Builder(this)
            .okHttpClient(client)
            // decoded pictures kept for instant redraw: a share of the heap, not Coil's default quarter (with largeHeap
            // that quarter of the large heap could hold well over 100 MB of chat screenshots)
            .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(IMAGE_MEMORY_SHARE).build() }
            .build()
    }

    /**
     * Android is short of memory, or the app went to the background: drops what can be rebuilt without the user
     * noticing. The open chat keeps its parsed messages (its list stays smooth); other chats' parsed messages go, and
     * the formatted-text / code caches shrink. Coil and the chat's web views trim themselves.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (waitingForAlpha) return
        @Suppress("DEPRECATION")
        val keep = when {
            // in the background and Android wants memory back
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> 0.25f
            // the app's screen was just left: only other chats go (coming back must stay instant)
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> 1f
            // on screen, but the phone is running low
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> 0.5f
            else -> return
        }
        ai.antigem.ui.chat.ChatFeedCache.trimToCurrent()
        // the open chat's newest part goes to disk: it shows at once if the process is ended and the chat opened again
        @Suppress("DEPRECATION")
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) ai.antigem.ui.chat.ChatTails.onAppHidden()
        if (keep < 1f) {
            ai.antigem.theme.trimThemeCardWallpapers()
            // other chats' newest parts kept in memory (their copies on disk stay)
            ai.antigem.ui.chat.ChatTails.trimMemory()
            ai.antigem.ui.components.CodeBlockCache.trim(keep)
            ai.antigem.ui.components.MarkdownTextCache.trim(keep)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // before anything can start WebView: the folder it keeps its data in, so an old AntiGem process that is stuck
        // closing (still holding WebView's lock) can't make WebView fail to start
        ai.antigem.ui.browser.WebViewDataDir.choose(this)
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
    override fun onCreate() {
        // Removing a focused AndroidView can trigger a focus search that recomposes a lazy list
        // while Compose is still applying changes. https://issuetracker.google.com/issues/469958424
        ComposeUiFlags.isBypassUnfocusableComposeViewEnabled = false
        // Compose 1.13 smart selection (long-press grows to the whole phone number / address / link) writes the
        // phone's suggested range into the selection unchecked: a reversed range crashed drawing the highlight
        // ("Start(69) or End(34) is out of range"). Off before any Compose code loads; plain select / copy stay.
        androidx.compose.foundation.ComposeFoundationFlags.isSmartSelectionEnabled = false
        super.onCreate()
        // a crash opens the crash screen (with the report) instead of the app just vanishing
        ai.antigem.crash.CrashHandler.install(this)
        // the crash screen's own process needs none of the startup below
        if (ai.antigem.crash.CrashHandler.isCrashProcess(this)) return
        // loads the saved server addresses, Remote mode and the SSH key into memory before anything connects
        ai.antigem.data.agent.agy.AgyProvider.init(this, ai.antigem.data.preferences.AuthPreferences(this))
        // Load the shared Compose state for Developer options before any screen takes a snapshot.
        ai.antigem.data.debug.DeveloperOptions.init(this)
        // whether replies show their cost (Settings → Appearance), from the prefs file just read
        ai.antigem.data.preferences.ReplyCostSetting.init(this)
        // jump-to-bottom button position, opacity, idle fade and gap above the input box
        ai.antigem.data.preferences.JumpButtonSetting.init(this)
        // the saved appearance, before the first screen draws
        ai.antigem.theme.ThemeManager.init(this)
        ai.antigem.theme.ModernUi.init(this)
        ai.antigem.theme.ChatWallpaper.init(this)
        // the terminal: the app theme's colors or Termux's own black look (Settings → Terminal)
        ai.antigem.theme.ThemeTerminal.init(this)
        ai.antigem.theme.CustomFonts.init(this)
        // The preview notice needs only local preferences, appearance and language.
        ai.antigem.i18n.LanguageManager.init(this)
        waitingForAlpha = BuildConfig.IS_ALPHA && !BuildConfig.DEBUG &&
            !previewPrefs.getBoolean("accepted", false)
        if (!waitingForAlpha) startBackgroundFeatures()
    }

    private val previewPrefs by lazy { getSharedPreferences("alpha_preview", Context.MODE_PRIVATE) }

    internal var waitingForAlpha = false
        private set

    internal fun acceptAlpha() {
        if (!waitingForAlpha) return
        previewPrefs.edit().putBoolean("accepted", true).apply()
        waitingForAlpha = false
        startBackgroundFeatures()
    }

    private fun startBackgroundFeatures() {
        // how the app talks to the Antigravity hub: gRPC, or its WebSocket once gRPC is gone (saved mode, default AUTO)
        ai.antigem.data.remote.core.hubws.HubTransport.init(this)
        // where chat pictures that arrive as data are kept as files (its trim runs in the background)
        ai.antigem.data.media.InlineMediaStore.init(this)
        // picture pets (pet packs): the list loads in the background; power state for their still frames
        ai.antigem.ui.components.pet.pack.PetPacks.init(this)
        ai.antigem.ui.components.pet.pack.PetStore.init(this)
        ai.antigem.ui.components.pet.pack.PackPower.start(this)
        UpdateCheckWorker.schedule(this)
        PluginUpdateCheckWorker.schedule(this)
        // mini app reminders and exact-time tasks: alarms again (Android may have dropped them), off the main thread
        ai.antigem.data.miniapps.MiniAppScheduler.rearmAsync(this)
        Thread { ai.antigem.ui.miniapps.MiniAppShortcuts.migrate(this) }.start()
        // Reconnects adb when Wireless debugging turns back on (it gets a new port every time)
        AdbConnectManager.init(this)
        // ADB / Shizuku / root: which one Android Automation uses, and Shizuku's binder listeners
        ai.antigem.data.adb.DeviceAccess.init(this)
        // the rooted Ubuntu chroot runtime: its installs and which one is in use (no root call here)
        ai.antigem.data.local.chroot.ChrootManager.init(this)
        // the normal APK installed over the chroot one: back to AntiGem's environment (the chroot can't run here)
        ai.antigem.data.local.chroot.ChrootManager.leaveIfNotInThisBuild(this)
        ai.antigem.data.ssh.SshSessionFactory.init(this)
        // Connect to PC: the paired PCs and the one in use (AuthPreferences reads the latter on its own too)
        ai.antigem.data.pc.PcConnect.init(this)
        // the cloud project new Antigravity chats start in (Remote Agents), before the first chat is created
        ai.antigem.data.agent.agy.AgyCloud.init(this)
    }
}

/** Share of the app's memory class Coil may use for decoded images (its default is 0.25). */
private const val IMAGE_MEMORY_SHARE = 0.15
