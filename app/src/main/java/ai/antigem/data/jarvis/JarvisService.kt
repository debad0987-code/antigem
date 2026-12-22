package ai.antigem.data.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import ai.antigem.MainActivity
import ai.antigem.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import ai.antigem.i18n.L
import java.util.UUID

/**
 * Keeps Jarvis reachable while hands-free mode is on (the screen can be off and another app in front): the microphone
 * for the wake phrase, the headset / Bluetooth button (one press talks or sends, two presses stop), and a notification
 * that shows what Jarvis is doing with Talk / Send / Stop buttons.
 */
class JarvisService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var session: MediaSession? = null
    private var clicks = 0
    private var clickJob: Job? = null
    private var foreground = false
    private var handledStart: String? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val request = intent?.getStringExtra(EXTRA_START)
        if (intent?.action == ACTION_STOP && request == null) {
            if (synchronized(lock) { requestedStart == handledStart } && JarvisController.isAttached) {
                JarvisController.setHandsFree(false)
            }
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SEND && synchronized(lock) { runningService !== this }) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        // Android's promise comes first: a service started with startForegroundService must reach startForeground in
        // time (and before it stops), or Android kills the whole app (ForegroundServiceDidNotStartInTimeException).
        if (!foreground && !enterForeground(intent)) {
            val latest = synchronized(lock) {
                (requestedStart == request).also { if (it) requestedStart = null }
            }
            if (latest && intent?.action == null && JarvisController.isAttached) {
                JarvisController.setHandsFree(false)
                JarvisController.showProblem(L.jarvis.service.handsFreeCouldntStartAndroidDoesnt)
            }
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val current = synchronized(lock) {
            val owner = request ?: handledStart
            if (requestedStart != owner) {
                false
            } else {
                handledStart = owner
                runningService = this
                true
            }
        }
        if (!current) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_TALK -> {
                if (JarvisController.isAttached) JarvisController.onMicPressed()
                return START_STICKY
            }
            ACTION_SEND -> {
                if (JarvisController.isAttached) JarvisController.finishListening()
                return START_STICKY
            }
        }
        acquireWakeLock()
        startMediaSession()
        job?.cancel()
        job = scope.launch {
            combine(JarvisController.phase, JarvisController.heard, JarvisTasks.tasks) { p, h, t -> Triple(p, h, t) }.collect { (p, h, tasks) ->
                val active = tasks.count { it.active }
                val needs = tasks.count { it.state.needsUser }
                val taskLine = when {
                    needs > 0 -> L.jarvis.service.countTasksNeedYou(needs)
                    active > 0 -> L.jarvis.service.countTasksRunning(active)
                    else -> ""
                }
                val text = when (p) {
                    JarvisController.Phase.LISTENING -> if (h.isNotBlank()) L.jarvis.service.listeningH(h) else L.jarvis.service.listening
                    JarvisController.Phase.THINKING -> L.jarvis.service.workingOnItTaskline(taskLine)
                    JarvisController.Phase.SPEAKING -> L.jarvis.service.speaking
                    JarvisController.Phase.OFF -> L.jarvis.service.jarvisIsOff
                    JarvisController.Phase.IDLE ->
                        (if (JarvisPreferences.hotword.value == "phrase") L.jarvis.service.sayPhrase(JarvisPreferences.wakePhrase.value.substringBefore(',').trim()) else L.jarvis.service.tapTalkToSpeak) + taskLine
                }
                runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(this@JarvisService, text, p)) }
            }
        }
        return START_STICKY
    }

    /**
     * Shows the notification and becomes a microphone foreground service. False when Android refuses: on Android 14+ a
     * microphone service can't start while AntiGem is in the background (SecurityException /
     * ForegroundServiceStartNotAllowedException).
     */
    private fun enterForeground(intent: Intent?): Boolean = try {
        val initial = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_NOTIFICATION, Notification::class.java) }
        val n = initial ?: initialNotification(this)
        if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NOTIF_ID, n)
        foreground = true
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "Jarvis could not go foreground", e)
        false
    }

    /** Headset and Bluetooth buttons reach Jarvis through a media session (works while no music app holds the button). */
    private fun startMediaSession() {
        if (session != null || !JarvisPreferences.headsetButton.value) return
        runCatching {
            val s = MediaSession(this, "JarvisHeadset")
            s.setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val ev = mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                    val handled = ev.keyCode == KeyEvent.KEYCODE_HEADSETHOOK || ev.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                        ev.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || ev.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE
                    if (!handled) return false
                    if (ev.action == KeyEvent.ACTION_UP) onHeadsetClick()
                    return true
                }
                override fun onPlay() = onHeadsetClick()
                override fun onPause() = onHeadsetClick()
            })
            @Suppress("DEPRECATION")
            s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
                    .setState(PlaybackState.STATE_PAUSED, 0, 1f)
                    .build()
            )
            s.isActive = true
            session = s
        }
    }

    private fun onHeadsetClick() {
        clicks++
        clickJob?.cancel()
        clickJob = scope.launch {
            delay(380)
            val n = clicks
            clicks = 0
            if (JarvisController.isAttached) JarvisController.onHeadsetClicks(n)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "antigem:jarvis").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    override fun onDestroy() {
        job?.cancel()
        clickJob?.cancel()
        scope.cancel()
        runCatching { session?.isActive = false; session?.release() }
        session = null
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        synchronized(lock) {
            if (runningService === this) {
                runningService = null
                if (requestedStart == handledStart) requestedStart = null
            }
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "JarvisService"
        private const val CHANNEL = "jarvis_hands_free"
        private const val NOTIF_ID = 7712
        private const val EXTRA_START = "start_request"
        private const val EXTRA_NOTIFICATION = "notification"
        const val ACTION_TALK = "ai.antigem.jarvis.TALK"
        const val ACTION_SEND = "ai.antigem.jarvis.SEND"
        const val ACTION_STOP = "ai.antigem.jarvis.STOP"

        private fun initialNotification(context: Context): Notification {
            ensureChannel(context)
            val text = if (JarvisPreferences.handsFree.value) L.jarvis.service.handsFreeIsOn else L.jarvis.service.jarvisIsListening
            return notification(context, text, JarvisController.Phase.IDLE)
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, L.jarvis.service.jarvisHandsFree, NotificationManager.IMPORTANCE_LOW).apply {
                    description = L.jarvis.service.shownWhileJarvisListensForYour
                    setShowBadge(false)
                })
            }
        }

        private fun notification(context: Context, text: String, phase: JarvisController.Phase): Notification {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            fun action(a: String, code: Int) =
                PendingIntent.getService(context, code, Intent(context, JarvisService::class.java).setAction(a), flags)
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val b = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif_jarvis)
                .setContentTitle(L.common.jarvis)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
            // Talk and Send only after unlocking (Android 12+): whoever holds a locked phone must not talk to Jarvis. Before
            // Android 12, Talk opens Jarvis' invisible screen, which Android also unlocks the phone for. Stop works locked.
            fun locked(label: String, pi: PendingIntent) =
                NotificationCompat.Action.Builder(0, label, pi).setAuthenticationRequired(true).build()
            val talk = if (Build.VERSION.SDK_INT >= 31) action(ACTION_TALK, 1)
            else PendingIntent.getActivity(context, 1, Intent(context, JarvisTalkActivity::class.java).setAction(JarvisLauncher.ACTION_TALK)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            if (phase == JarvisController.Phase.LISTENING) b.addAction(locked(L.common.send, action(ACTION_SEND, 3)))
            else b.addAction(locked(L.jarvis.service.talk, talk))
            b.addAction(0, L.common.stop, action(ACTION_STOP, 2))
            return b.build()
        }

        // start/stop are called from any thread (the Jarvis MCP settings tool runs on a worker thread)
        private val lock = Any()
        private var requestedStart: String? = null
        private var runningService: JarvisService? = null

        fun start(context: Context) = requestStart(context, action = null)

        private fun requestStart(context: Context, action: String?) {
            val id = UUID.randomUUID().toString()
            val intent = Intent(context, JarvisService::class.java).setAction(action)
                .putExtra(EXTRA_START, id)
                .putExtra(EXTRA_NOTIFICATION, initialNotification(context))
            synchronized(lock) {
                val previous = requestedStart
                requestedStart = id
                try {
                    ContextCompat.startForegroundService(context, intent)
                } catch (e: RuntimeException) {
                    requestedStart = previous
                    throw e
                }
            }
        }

        /** The service is up (hands-free, or a talk from the floating orb). */
        val isRunning: Boolean get() = synchronized(lock) { runningService != null }

        /**
         * Talk from outside the app (the floating orb): starts the microphone service when it isn't up and starts
         * listening. Android lets it use the microphone because the floating orb is on screen. Stop it with [stop].
         */
        fun talk(context: Context) = requestStart(context, ACTION_TALK)

        fun stop() {
            val service = synchronized(lock) {
                requestedStart = null
                runningService.also { runningService = null }
            } ?: return
            // A pending start promotes itself before seeing that its request was cancelled. An older instance
            // can only stop the last Android start it handled, even if another start has reached the OS meanwhile.
            service.scope.launch {
                if (synchronized(lock) { requestedStart == null && runningService == null }) {
                    service.stopSelfResult(service.lastStartId)
                }
            }
        }
    }
}
