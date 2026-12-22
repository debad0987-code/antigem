package ai.antigem.data.attention

import ai.antigem.R
import ai.antigem.data.attention.AttentionHub.ChatState
import ai.antigem.data.attention.AttentionHub.Item
import ai.antigem.data.homescreen.HomeIcons
import ai.antigem.data.homescreen.HomeLinks
import ai.antigem.data.jarvis.JarvisController
import ai.antigem.data.jarvis.JarvisManagers
import ai.antigem.data.jarvis.JarvisPreferences
import ai.antigem.data.jarvis.JarvisTasks
import ai.antigem.i18n.L
import ai.antigem.ui.chat.ChatViewModel
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Tells the user when a chat needs them or has finished, from [AttentionHub]:
 * - AntiGem in front, that chat on screen: nothing (they see it);
 * - AntiGem in front, another chat: a small banner at the top ([banner], drawn by AttentionBanner);
 * - AntiGem in the background or the screen off: a notification, one per chat, updated in place and removed once it
 *   is answered anywhere (in the app, on the computer, from the notification).
 * Approvals get Approve / Deny and simple questions their options right in the notification (on Android 12+ they ask
 * to unlock first); finished chats get Reply. Jarvis' own chats and tasks are left to Jarvis.
 *
 * Runs on [AttentionHub]'s thread and only when the feed changes.
 */
object AgentNotifier {
    internal const val CH_NEEDS = "agent_needs_you"
    internal const val CH_DONE = "agent_finished"
    private const val NOTIF_ID = 7802
    private const val TAG_NEEDS = "needs:"
    private const val TAG_DONE = "done:"

    private lateinit var app: Application
    private var vm: ChatViewModel? = null
    private var prefs: SharedPreferences? = null
    private var started = false
    private var startedAt = 0L

    private val _on = MutableStateFlow(true)
    /** The whole system (Settings → Agents → Chat notifications): off = no notification, no banner, no "Working" line. */
    val notificationsOn: StateFlow<Boolean> = _on.asStateFlow()

    fun setNotificationsOn(on: Boolean) {
        _on.value = on
        prefs?.edit()?.putBoolean("notifications_on", on)?.apply()
        AttentionHub.scope.launch {
            if (!on) {
                AttentionHub.chats.value.keys.forEach { cancelFor(it) }
                dismissBanner()
            }
            updateWorkingLine(AttentionHub.chats.value)
        }
    }

    // each kind of alert, while the system is on
    private val needsOn get() = _on.value && _needsYou.value
    private val doneOn get() = _on.value && _finished.value
    private val bannerOn get() = _on.value && _bannerOn.value

    private val _needsYou = MutableStateFlow(true)
    /** Notify when a chat waits for an approval or an answer. */
    val notifyNeedsYou: StateFlow<Boolean> = _needsYou.asStateFlow()

    private val _finished = MutableStateFlow(true)
    /** Notify when a chat finishes (or stops with an error). */
    val notifyFinished: StateFlow<Boolean> = _finished.asStateFlow()

    private val _bannerOn = MutableStateFlow(true)
    /** While AntiGem is in front: a banner for other chats. */
    val inAppBanner: StateFlow<Boolean> = _bannerOn.asStateFlow()

    fun setNotifyNeedsYou(on: Boolean) {
        _needsYou.value = on
        prefs?.edit()?.putBoolean("notify_needs_you", on)?.apply()
        if (!on) AttentionHub.scope.launch { AttentionHub.chats.value.keys.forEach { cancel(TAG_NEEDS + it) } }
    }

    fun setNotifyFinished(on: Boolean) {
        _finished.value = on
        prefs?.edit()?.putBoolean("notify_finished", on)?.apply()
        if (!on) AttentionHub.scope.launch { AttentionHub.chats.value.keys.forEach { cancel(TAG_DONE + it) } }
    }

    private val _vibrateNeeds = MutableStateFlow(true)
    /** A short double buzz when a chat starts waiting for an approval or an answer (Settings → Agents). */
    val vibrateNeedsYou: StateFlow<Boolean> = _vibrateNeeds.asStateFlow()

    fun setVibrateNeedsYou(on: Boolean) {
        _vibrateNeeds.value = on
        prefs?.edit()?.putBoolean("vibrate_needs_you", on)?.apply()
    }

    fun setInAppBanner(on: Boolean) {
        _bannerOn.value = on
        prefs?.edit()?.putBoolean("in_app_banner", on)?.apply()
        if (!on) dismissBanner()
    }

    enum class BannerKind { NEEDS, DONE, FAILED }

    data class Banner(
        val chatId: String,
        val agent: ai.antigem.domain.model.AgentKind,
        val title: String,
        val kind: BannerKind,
        val text: String,
        val item: Item?,
        /** Approve / Deny or the question's options can be shown on the banner. */
        val canAnswer: Boolean,
        val key: Long
    )

    private val _banner = MutableStateFlow<Banner?>(null)
    val banner: StateFlow<Banner?> = _banner.asStateFlow()

    fun dismissBanner() {
        _banner.value = null
    }

    /** Dismisses the banner only if it is still the one with [key] (a swipe must not remove a newer banner). */
    fun dismissBanner(key: Long) {
        _banner.value?.takeIf { it.key == key }?.let { _banner.compareAndSet(it, null) }
    }

    private val _workingLine = MutableStateFlow<String?>(null)
    /** "Working: <chat>" / "2 chats working" for the app's ongoing notification; null when no chat works. */
    val workingLine: StateFlow<String?> = _workingLine.asStateFlow()

    // ------------------------------------------------------------------ for the pets

    enum class PetCue { NEEDS_YOU, DONE, FAILED }

    /** Something a pet reacts to: a chat (not the one on screen) needs the user, finished or failed. */
    data class PetEvent(val cue: PetCue, val chatTitle: String)

    private val _petEvents = MutableSharedFlow<PetEvent>(extraBufferCapacity = 4)
    val petEvents: SharedFlow<PetEvent> = _petEvents.asSharedFlow()

    private val _waitingChats = MutableStateFlow(0)
    /** How many chats wait for the user (an approval or an answer): the pets' badge. Teams' Needs-you items count too. */
    val waitingChats: StateFlow<Int> = _waitingChats.asStateFlow()
    @Volatile private var genericWaiting = 0
    @Volatile private var teamWaiting = 0

    /** Teams (docs/teams/07-pets.md § 2): its Needs-you count joins the pet's badge. */
    fun setTeamWaiting(n: Int) {
        teamWaiting = n
        _waitingChats.value = genericWaiting + teamWaiting
    }

    /** Teams' news for the pet (a reply or result for the user while the app is open, something that needs the user). */
    fun teamPet(cue: PetCue, line: String) {
        _petEvents.tryEmit(PetEvent(cue, line))
    }

    /**
     * The chat a double-tap on the pet opens: the one waiting for the user the longest, else the one working that
     * started last; null: none (open the app on the chat it shows).
     */
    fun bestChatToOpen(): Pair<String, ai.antigem.domain.model.AgentKind>? {
        if (!started) return null
        val chats = AttentionHub.chats.value.values.filter { eligible(it) }
        val best = chats.filter { it.isWaiting }.minByOrNull { c -> c.waiting.minOf { it.since } }
            ?: chats.filter { it.state == AttentionHub.WORKING }.maxByOrNull { it.started }
        return best?.let { it.id to it.agent }
    }

    /** A chat in the pet's glance, with the title the chat list shows. */
    data class GlanceChat(val chat: ChatState, val title: String)

    /**
     * The chats the pet's glance shows: waiting for the user (longest first), working (newest first), then finished
     * in the last half hour (newest first); at most [max].
     */
    fun glanceChats(now: Map<String, ChatState>, max: Int = 6): List<GlanceChat> {
        if (!started) return emptyList()
        val recent = System.currentTimeMillis() - 30 * 60_000L
        fun rank(c: ChatState) = when {
            c.isWaiting -> 0
            c.state == AttentionHub.WORKING -> 1
            else -> 2
        }
        return now.values
            .filter { c -> c.isWaiting || c.state == AttentionHub.WORKING || ((c.state == AttentionHub.DONE || c.state == AttentionHub.FAILED) && c.ended >= recent) }
            .filter { eligible(it) }
            .sortedWith(compareBy<ChatState>({ rank(it) }, { c ->
                when (rank(c)) {
                    0 -> c.waiting.minOf { it.since }
                    1 -> -c.started
                    else -> -c.ended
                }
            }))
            .take(max)
            .mapNotNull { c -> titleOf(c)?.let { GlanceChat(c, it) } }
    }

    private fun petCue(c: ChatState, cue: PetCue, visible: Boolean, open: String?) {
        if (visible && c.id == open) return
        val title = titleOf(c) ?: return
        _petEvents.tryEmit(PetEvent(cue, title))
    }

    // only touched on AttentionHub's thread
    private var prev: Map<String, ChatState> = emptyMap()
    private val announced = HashSet<String>()
    private val endSeen = HashMap<String, Long>()
    private var bannerKey = 0L

    @Synchronized
    fun start(application: Application, viewModel: ChatViewModel) {
        if (started) return
        started = true
        app = application
        vm = viewModel
        startedAt = System.currentTimeMillis()
        prefs = application.getSharedPreferences("chat_alerts", Context.MODE_PRIVATE).also { p ->
            _on.value = p.getBoolean("notifications_on", true)
            _needsYou.value = p.getBoolean("notify_needs_you", true)
            _finished.value = p.getBoolean("notify_finished", true)
            _bannerOn.value = p.getBoolean("in_app_banner", true)
            _vibrateNeeds.value = p.getBoolean("vibrate_needs_you", true)
        }
        AttentionHub.scope.launch { AttentionHub.chats.collect { onChats(it) } }
        AttentionHub.scope.launch {
            combine(viewModel.currentConversation, AttentionHub.appVisible) { c, visible -> c?.id to visible }
                .distinctUntilChanged()
                .collect { (open, visible) -> onScreen(open, visible) }
        }
    }

    // ------------------------------------------------------------------ deciding

    private fun onChats(now: Map<String, ChatState>) {
        val visible = AttentionHub.appVisible.value
        val open = vm?.currentConversation?.value?.id
        for (c in now.values) {
            val before = prev[c.id]
            if (c.waiting != before?.waiting) onWaitingChanged(c, visible, open)
            if ((c.state == AttentionHub.DONE || c.state == AttentionHub.FAILED) && c.ended >= startedAt && endSeen[c.id] != c.ended) {
                endSeen[c.id] = c.ended
                onEnded(c, visible, open)
            }
        }
        val live = HashSet<String>()
        now.values.forEach { c -> c.waiting.forEach { live += key(c.id, it.id) } }
        announced.retainAll(live)
        endSeen.keys.retainAll(now.keys)
        prev = now
        updateWorkingLine(now)
        genericWaiting = now.values.count { it.isWaiting && eligible(it) }
        _waitingChats.value = genericWaiting + teamWaiting
    }

    private fun key(chat: String, item: String) = chat + "\u0000" + item

    private fun onWaitingChanged(c: ChatState, visible: Boolean, open: String?) {
        val fresh = c.waiting.filter { announced.add(key(c.id, it.id)) }
        val b = _banner.value
        if (b != null && b.chatId == c.id && b.kind == BannerKind.NEEDS && c.waiting.none { it.id == b.item?.id }) {
            // its request was answered: the chat's next one, or nothing
            if (c.waiting.isEmpty()) dismissBanner() else showBanner(c, BannerKind.NEEDS, c.waiting.first())
        }
        if (c.waiting.isEmpty()) {
            cancel(TAG_NEEDS + c.id)
            return
        }
        if (!eligible(c)) return
        if (fresh.isNotEmpty() && fresh.first().since >= startedAt) {
            petCue(c, PetCue.NEEDS_YOU, visible, open)
            // on any screen, even this chat's: the user may be reading something else while it waits
            if (_vibrateNeeds.value) buzzNeeds()
        }
        if (fresh.isEmpty()) {
            // one of several was answered: the notification shows the next, quietly
            if (!visible && needsOn) postNeeds(c, alert = false)
            return
        }
        when {
            visible && c.id == open -> Unit
            // a request that waited from before the app started is in the chat list already: no banner for it
            visible -> if (bannerOn && fresh.first().since >= startedAt) showBanner(c, BannerKind.NEEDS, fresh.first())
            needsOn -> postNeeds(c, alert = true)
        }
    }

    /** Two short pulses, so it does not feel like the single "chat finished" buzz (ChatCompletionMonitor). */
    @Suppress("DEPRECATION")
    private fun buzzNeeds() {
        runCatching {
            val v = app.getSystemService(Vibrator::class.java) ?: return
            val pattern = longArrayOf(0, 40, 90, 40)
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1)) else v.vibrate(pattern, -1)
        }
    }

    private fun onEnded(c: ChatState, visible: Boolean, open: String?) {
        cancel(TAG_NEEDS + c.id)
        if (!eligible(c)) return
        val failed = c.state == AttentionHub.FAILED
        petCue(c, if (failed) PetCue.FAILED else PetCue.DONE, visible, open)
        when {
            visible && c.id == open -> Unit
            visible -> if (bannerOn) showBanner(c, if (failed) BannerKind.FAILED else BannerKind.DONE, null)
            doneOn -> postDone(c)
        }
    }

    private fun onScreen(open: String?, visible: Boolean) {
        if (visible && open != null) {
            // the user is in the chat now: its notifications and banner are done with
            cancel(TAG_NEEDS + open)
            cancel(TAG_DONE + open)
            if (_banner.value?.chatId == open) dismissBanner()
        }
        if (!visible) {
            dismissBanner()
            // what still waits goes to the notification shade, quietly (it was on a banner or on screen)
            if (needsOn) {
                for (c in AttentionHub.chats.value.values) if (c.isWaiting && eligible(c)) postNeeds(c, alert = false)
            }
        }
    }

    /** A chat the user has in the chat list, not one Jarvis runs (Jarvis tells about its own). */
    private fun eligible(c: ChatState): Boolean {
        if (JarvisPreferences.isJarvisChat(c.id) || JarvisTasks.isTask(c.id) || JarvisManagers.isTextManager(c.id)) return false
        // a Teams member's chat: Teams tells the user itself (docs/teams/06-notifications.md)
        if (ai.antigem.data.agent.HiddenChats.isQuiet(c.id)) return false
        return titleOf(c) != null
    }

    private fun titleOf(c: ChatState): String? =
        vm?.allConversations?.value?.firstOrNull { it.id == c.id }?.title?.takeIf { it.isNotBlank() }

    private fun updateWorkingLine(now: Map<String, ChatState>) {
        val working = now.values.filter { it.state == AttentionHub.WORKING && eligible(it) }
        _workingLine.value = if (!_on.value) null else when (working.size) {
            0 -> null
            1 -> titleOf(working[0])?.let { L.attention.notifier.workingOnValue(it) }
            else -> L.attention.notifier.chatsWorking(working.size)
        }
    }

    // ------------------------------------------------------------------ wording

    private val commandTools = setOf("Bash", "bash", "shell", "run_command", "item/commandExecution/requestApproval", "execCommandApproval")
    private val editTools = setOf("Edit", "Write", "MultiEdit", "NotebookEdit", "edit", "write", "patch", "item/fileChange/requestApproval", "applyPatchApproval")

    /** One line: what the chat waits for. */
    fun describe(item: Item): String = when (item.kind) {
        AttentionHub.QUESTION -> item.text.takeIf { it.isNotBlank() }?.let { L.attention.notifier.asksValue(it) } ?: L.attention.notifier.asksAQuestion
        AttentionHub.PLAN -> L.attention.notifier.planReady
        else -> {
            val t = item.text
            when {
                item.tool in commandTools && t.isNotBlank() -> L.attention.notifier.wantsToRunValue(t)
                item.tool in editTools -> if (t.isNotBlank()) L.attention.notifier.wantsToEditValue(t) else L.attention.notifier.wantsToEditFiles
                t.isNotBlank() -> L.attention.notifier.wantsToUseValue(t)
                else -> L.attention.notifier.wantsYourApproval
            }
        }
    }

    /** A command that deletes, force-pushes and the like (approved only with the phone unlocked). */
    private fun isRisky(item: Item) = item.tool in commandTools && JarvisController.bashRisk(item.text) == JarvisController.Risk.RISKY

    private fun endedText(c: ChatState): String = when {
        c.state == AttentionHub.FAILED -> listOfNotNull(L.attention.notifier.stoppedWithError, c.error.takeIf { it.isNotBlank() }).joinToString(": ")
        c.final.isNotBlank() -> c.final
        else -> duration(c)?.let { L.attention.notifier.finishedInValue(it) } ?: L.attention.notifier.finished
    }

    private fun duration(c: ChatState): String? {
        if (c.started <= 0 || c.ended <= c.started) return null
        val s = (c.ended - c.started) / 1000
        return when {
            s < 60 -> "${s}s"
            s < 3600 -> "${s / 60}m ${s % 60}s"
            else -> "${s / 3600}h ${(s % 3600) / 60}m"
        }
    }

    // ------------------------------------------------------------------ banner

    /**
     * No timer: a banner stays until the user swipes it away, closes it, opens it, goes to that chat, its request is
     * answered, a newer banner takes its place or the app goes to the background.
     */
    private fun showBanner(c: ChatState, kind: BannerKind, item: Item?) {
        val cur = _banner.value
        // a request of another chat stays up; a "finished" does not push it away
        if (cur != null && cur.kind == BannerKind.NEEDS && cur.chatId != c.id && kind != BannerKind.NEEDS) return
        val title = titleOf(c) ?: return
        val text = if (item != null) describe(item) else endedText(c)
        val k = ++bannerKey
        _banner.value = Banner(c.id, c.agent, title, kind, text, item, item != null && AttentionHub.canAnswerOutside(c, item), k)
    }

    // ------------------------------------------------------------------ notifications

    private fun nm() = NotificationManagerCompat.from(app)

    private fun cancel(tag: String) {
        if (!started) return
        runCatching { nm().cancel(tag, NOTIF_ID) }
    }

    /** The chat's notifications are no longer needed (it was answered, or opened from them). */
    fun cancelFor(chatId: String) {
        cancel(TAG_NEEDS + chatId)
        cancel(TAG_DONE + chatId)
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val sys = app.getSystemService(NotificationManager::class.java) ?: return
        if (sys.getNotificationChannel(CH_NEEDS) == null) {
            sys.createNotificationChannel(NotificationChannel(CH_NEEDS, L.attention.notifier.needsYouChannel, NotificationManager.IMPORTANCE_HIGH).apply {
                description = L.attention.notifier.needsYouChannelInfo
            })
        }
        if (sys.getNotificationChannel(CH_DONE) == null) {
            sys.createNotificationChannel(NotificationChannel(CH_DONE, L.attention.notifier.finishedChannel, NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = L.attention.notifier.finishedChannelInfo
            })
        }
    }

    private fun canPost(): Boolean = started && runCatching { nm().areNotificationsEnabled() }.getOrDefault(false)

    private fun notify(tag: String, n: android.app.Notification) {
        runCatching { nm().notify(tag, NOTIF_ID, n) }
    }

    private fun postNeeds(c: ChatState, alert: Boolean) {
        val item = c.waiting.firstOrNull() ?: return
        if (!canPost()) return
        val title = titleOf(c) ?: return
        ensureChannels()
        val text = describe(item)
        val big = buildString {
            append(text)
            item.detail.takeIf { it.isNotBlank() && it != item.text }?.let { append('\n').append(it) }
            if (c.waiting.size > 1) append('\n').append(L.attention.notifier.moreWaiting(c.waiting.size - 1))
        }
        val b = NotificationCompat.Builder(app, CH_NEEDS)
            .setSmallIcon(R.drawable.ic_notif_attention)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(HomeIcons.agentLabel(c.agent))
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setWhen(item.since.takeIf { it > 0 } ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openIntent(c))
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert)
            .setSilent(!alert)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(CH_NEEDS, L.attention.notifier.aChatNeedsYou))
        var actions = 0
        if (AttentionHub.canAnswerOutside(c, item)) {
            if (AttentionHub.isYesNo(item)) {
                // before Android 12 an action cannot ask to unlock: a risky command is approved in the app only
                if (Build.VERSION.SDK_INT >= 31 || !isRisky(item)) {
                    b.addAction(answerAction(c, item, "approve", null, L.attention.notifier.approve, unlock = true)); actions++
                }
                b.addAction(answerAction(c, item, "deny", null, if (item.kind == AttentionHub.PLAN) L.attention.agentNotifier.keepPlanning else L.attention.notifier.deny, unlock = false)); actions++
            } else {
                item.options.take(3).forEach { o -> b.addAction(answerAction(c, item, "answer", o, o, unlock = true)); actions++ }
            }
        }
        if (actions < 3) b.addAction(0, L.attention.notifier.open, openIntent(c))
        notify(TAG_NEEDS + c.id, b.build())
    }

    private fun postDone(c: ChatState) {
        if (!canPost()) return
        val title = titleOf(c) ?: return
        ensureChannels()
        val failed = c.state == AttentionHub.FAILED
        val text = endedText(c)
        val sub = listOfNotNull(
            HomeIcons.agentLabel(c.agent),
            duration(c)?.takeIf { !failed && c.final.isNotBlank() }?.let { L.attention.notifier.finishedInValue(it) }
        ).joinToString(" · ")
        val b = NotificationCompat.Builder(app, CH_DONE)
            .setSmallIcon(if (failed) R.drawable.ic_notif_attention else R.drawable.ic_notif_check)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(sub)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setWhen(c.ended)
            .setShowWhen(true)
            .setContentIntent(openIntent(c))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(CH_DONE, L.attention.notifier.aChatFinished))
            .addAction(replyAction(c, title))
            .addAction(0, L.attention.notifier.open, openIntent(c))
        notify(TAG_DONE + c.id, b.build())
    }

    /** After a reply from the notification: says it was sent (or why not), quietly. */
    fun showReplyResult(chatId: String, agent: ai.antigem.domain.model.AgentKind, error: String?) {
        if (!canPost()) return
        if (error == null) {
            cancel(TAG_DONE + chatId)
            return
        }
        val title = vm?.allConversations?.value?.firstOrNull { it.id == chatId }?.title ?: "AntiGem"
        val n = NotificationCompat.Builder(app, CH_DONE)
            .setSmallIcon(R.drawable.ic_notif_attention)
            .setContentTitle(title)
            .setContentText(L.attention.notifier.didNotWorkValue(error))
            .setContentIntent(openIntent(chatId, agent))
            .setAutoCancel(true)
            .setSilent(true)
            .build()
        notify(TAG_DONE + chatId, n)
    }

    private fun publicVersion(channel: String, text: String) = NotificationCompat.Builder(app, channel)
        .setSmallIcon(R.drawable.ic_notif_attention)
        .setContentTitle("AntiGem")
        .setContentText(text)
        .build()

    private fun openIntent(c: ChatState) = openIntent(c.id, c.agent)

    private fun openIntent(chatId: String, agent: ai.antigem.domain.model.AgentKind): PendingIntent =
        PendingIntent.getActivity(
            app, ("open|$chatId").hashCode(),
            HomeLinks.intent(app, HomeLinks.Target.Chat(agent, chatId)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun receiverIntent(action: String, c: ChatState) = Intent(app, AttentionActionReceiver::class.java)
        .setAction(action)
        .putExtra(AttentionActionReceiver.EXTRA_CHAT, c.id)
        .putExtra(AttentionActionReceiver.EXTRA_AGENT, c.agent.name)

    private fun answerAction(c: ChatState, item: Item, action: String, answer: String?, title: String, unlock: Boolean): NotificationCompat.Action {
        val i = receiverIntent(AttentionActionReceiver.ACTION_ANSWER, c)
            .putExtra(AttentionActionReceiver.EXTRA_ITEM, item.id)
            .putExtra(AttentionActionReceiver.EXTRA_DO, action)
            .putExtra(AttentionActionReceiver.EXTRA_ANSWER, answer)
        val pi = PendingIntent.getBroadcast(app, "$action|${c.id}|${item.id}|$answer".hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(0, title, pi).setAuthenticationRequired(unlock).build()
    }

    private fun replyAction(c: ChatState, title: String): NotificationCompat.Action {
        val input = RemoteInput.Builder(AttentionActionReceiver.KEY_REPLY).setLabel(L.attention.notifier.replyToValue(title)).build()
        // the typed text is added to the intent: it must stay mutable
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(app, "reply|${c.id}".hashCode(), receiverIntent(AttentionActionReceiver.ACTION_REPLY, c), flags)
        return NotificationCompat.Action.Builder(0, L.attention.notifier.reply, pi)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            // a message makes the agent act: not from a locked phone
            .setAuthenticationRequired(true)
            .build()
    }
}
