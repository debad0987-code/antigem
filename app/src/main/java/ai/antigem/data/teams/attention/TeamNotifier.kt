package ai.antigem.data.teams.attention

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import ai.antigem.R
import ai.antigem.data.attention.AttentionActionReceiver
import ai.antigem.data.attention.AttentionHub
import ai.antigem.data.homescreen.HomeLinks
import ai.antigem.data.teams.ChatKind
import ai.antigem.data.teams.Member
import ai.antigem.data.teams.TeamChat
import ai.antigem.data.teams.TeamCore
import java.util.concurrent.ConcurrentHashMap
import ai.antigem.i18n.L

/**
 * Teams' own notifications (docs/teams/06-notifications.md): only level-2 lines (a member answering the user, the host or
 * lead answering), never side chats or chain lines; one notification per chat updated in place (MessagingStyle with the
 * members' names), grouped per team, quiet when it updates within 2 min, at most 8 an hour (more fold into one summary),
 * nothing while the chat is on screen. Reply from the notification writes in the chat.
 */
object TeamNotifier {
    const val CH_MESSAGES = "teams_messages"
    const val CH_UPDATES = "teams_updates"
    private const val ID = 7803
    private const val TAG_CHAT = "team:"
    private const val TAG_SUMMARY = "team:summary"
    private const val GROUP = "ai.antigem.teams"
    private const val WINDOW_MS = 2 * 60_000L
    private const val PER_HOUR = 8

    private data class Msg(val name: String, val text: String, val at: Long)

    private val unseen = ConcurrentHashMap<String, MutableList<Msg>>()
    private val lastPosted = ConcurrentHashMap<String, Long>()
    private val posts = ArrayDeque<Long>()
    @Volatile private var folded = 0

    /** Held during quiet hours: (updates, needs you); one summary when they end. */
    @Volatile private var heldUpdates = 0
    @Volatile private var heldNeeds = 0
    @Volatile private var wasQuiet = false

    /** Quiet now: Android's Do Not Disturb (when followed) or the user's own hours. */
    fun isQuiet(): Boolean {
        val app = runCatching { TeamCore.app }.getOrNull() ?: return false
        val q = TeamCore.company.value.quiet
        if (q.followDnd) {
            val nm = app.getSystemService(NotificationManager::class.java)
            if (nm != null && nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return true
        }
        if (!q.ownHours) return false
        fun mins(s: String) = s.split(":").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        val cal = java.util.Calendar.getInstance()
        val now = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val from = mins(q.from); val to = mins(q.to)
        return if (from <= to) now in from until to else now >= from || now < to
    }

    /** Called every minute by the core: quiet hours ended → one summary of what was held. */
    fun tick() {
        val quiet = isQuiet()
        if (wasQuiet && !quiet && (heldUpdates > 0 || heldNeeds > 0)) {
            val app = runCatching { TeamCore.app }.getOrNull()
            if (app != null) postAwaySummary(app)
            heldUpdates = 0; heldNeeds = 0
        }
        wasQuiet = quiet
    }

    fun onLine(chat: TeamChat, m: Member, text: String, level: Int, seq: Long) {
        if (level < 2 || chat.kind == ChatKind.SIDE) return
        if (chat.notifyMode == "off" || chat.mutedUntil > System.currentTimeMillis()) return
        val mode = TeamCore.company.value.notifyMode
        if (mode != "smart") return
        if (TeamCore.member(m.id)?.notify == "off") return
        // the app is open: the chat's dot and the pet show it, never a system notification (06 § Being-there rule)
        if (AttentionHub.appVisible.value) {
            ai.antigem.data.attention.AgentNotifier.teamPet(ai.antigem.data.attention.AgentNotifier.PetCue.DONE, "${m.name}: ${text.take(60)}")
            return
        }
        if (isQuiet()) { heldUpdates++; return }
        val app = runCatching { TeamCore.app }.getOrNull() ?: return
        val nm = NotificationManagerCompat.from(app)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(app)
        val now = System.currentTimeMillis()
        val list = unseen.getOrPut(chat.id) { mutableListOf() }
        synchronized(list) { list += Msg(m.name, text, now); while (list.size > 6) list.removeAt(0) }
        // rate: at most PER_HOUR new alerts; beyond, one quiet summary line
        val fresh = now - (lastPosted[chat.id] ?: 0) > WINDOW_MS
        if (fresh) {
            synchronized(posts) {
                while (posts.isNotEmpty() && now - posts.first() > 3_600_000) posts.removeFirst()
                if (posts.size >= PER_HOUR) { folded++; postSummary(app); return }
                posts.addLast(now)
            }
        }
        lastPosted[chat.id] = now
        val me = Person.Builder().setName("You").build()
        val style = NotificationCompat.MessagingStyle(me).setConversationTitle(chat.title).setGroupConversation(chat.memberIds.size > 1)
        synchronized(list) { list.forEach { style.addMessage(it.text.take(500), it.at, Person.Builder().setName(it.name).build()) } }
        val open = PendingIntent.getActivity(app, ("team|${chat.id}").hashCode(), HomeLinks.intent(app, HomeLinks.Target.TeamChat(chat.id)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(app, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_check)
            .setStyle(style)
            .setContentTitle(chat.title)
            .setContentText("${m.name}: ${text.take(120)}")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!fresh)
            .setSilent(!fresh)
            .setGroup(GROUP + (chat.teamId?.let { ".$it" } ?: ""))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(replyAction(app, chat))
            .addAction(0, L.teams.teamNotifier.open, open)
            .build()
        runCatching { nm.notify(TAG_CHAT + chat.id, ID, n) }
    }

    /** A level-2 line from the core (a task report or question for the user). */
    fun onCore(chat: TeamChat, title: String, text: String, seq: Long) =
        onLine(chat, Member(id = "core", name = title, agent = "CLAUDE"), text, 2, seq)

    /** The chat was opened: its notification goes, its lines are seen. */
    fun clear(chatId: String) {
        unseen.remove(chatId)
        val app = runCatching { TeamCore.app }.getOrNull() ?: return
        runCatching { NotificationManagerCompat.from(app).cancel(TAG_CHAT + chatId, ID) }
    }

    private fun postSummary(app: android.content.Context) {
        val open = PendingIntent.getActivity(app, "team|summary".hashCode(), HomeLinks.intent(app, HomeLinks.Target.OpenPage(HomeLinks.Page.CHAT)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(app, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_check)
            .setContentTitle(L.teams.teamNotifier.teams)
            .setContentText(L.teams.teamNotifier.foldedMoreUpdates(folded))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(true)
            .setGroup(GROUP)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(TAG_SUMMARY, ID, n) }
    }

    private fun replyAction(app: android.content.Context, chat: TeamChat): NotificationCompat.Action {
        val input = RemoteInput.Builder(AttentionActionReceiver.KEY_REPLY).setLabel(L.teams.teamNotifier.writeToTitle(chat.title)).build()
        val i = Intent(app, AttentionActionReceiver::class.java).setAction(AttentionActionReceiver.ACTION_TEAM_REPLY)
            .putExtra(AttentionActionReceiver.EXTRA_CHAT, chat.id)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(app, "teamreply|${chat.id}".hashCode(), i, flags)
        return NotificationCompat.Action.Builder(0, "Reply", pi).addRemoteInput(input).setAllowGeneratedReplies(false)
            .setAuthenticationRequired(true).build()
    }

    // ------------------------------------------------------------------ needs you (level 3)

    private const val CH_NEEDS = "teams_needs_you"
    private const val ID_NEEDS = 7804

    fun onNeeds(item: ai.antigem.data.teams.safety.TeamNeeds.Item) {
        val name = item.memberId?.let { TeamCore.member(it)?.name } ?: L.teams.teamNotifier.teams
        ai.antigem.data.attention.AgentNotifier.teamPet(ai.antigem.data.attention.AgentNotifier.PetCue.NEEDS_YOU, L.teams.teamNotifier.nameNeedsYou(name))
        if (TeamCore.company.value.notifyMode == "off") return
        if (AttentionHub.appVisible.value) return
        if (isQuiet() && !TeamCore.company.value.quiet.stillBlocked) { heldNeeds++; return }
        val app = runCatching { TeamCore.app }.getOrNull() ?: return
        val nm = NotificationManagerCompat.from(app)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(app)
        val open = PendingIntent.getActivity(app, ("needs|${item.id}").hashCode(), HomeLinks.intent(app, HomeLinks.Target.TeamNeeds),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val what = when (item.kind) {
            "approval" -> L.teams.teamNotifier.nameWantsToRunValue(name, item.text.take(140))
            "question" -> "$name asks: ${item.text.take(140)}"
            else -> item.text.take(160)
        }
        val n = NotificationCompat.Builder(app, CH_NEEDS)
            .setSmallIcon(R.drawable.ic_notif_attention)
            .setContentTitle(L.teams.teamNotifier.nameNeedsYou(name))
            .setContentText(what)
            .setSubText(item.why.take(80))
            .setStyle(NotificationCompat.BigTextStyle().bigText("$what\n${item.why}"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // risky or outward: approved inside the app only (docs/teams/09-safety.md)
            .addAction(0, L.teams.teamNotifier.open, open)
            .build()
        runCatching { nm.notify("team-needs:" + item.id, ID_NEEDS, n) }
    }

    fun clearNeeds(id: String) {
        val app = runCatching { TeamCore.app }.getOrNull() ?: return
        runCatching { NotificationManagerCompat.from(app).cancel("team-needs:$id", ID_NEEDS) }
    }

    private fun postAwaySummary(app: android.content.Context) {
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return
        ensureChannel(app)
        val open = PendingIntent.getActivity(app, "team|away".hashCode(), HomeLinks.intent(app, HomeLinks.Target.TeamNeeds),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = listOfNotNull(heldUpdates.takeIf { it > 0 }?.let { L.teams.teamNotifier.countUpdates(it) }, heldNeeds.takeIf { it > 0 }?.let { L.teams.teamNotifier.valueNeedYou(it) }).joinToString(", ")
        val n = NotificationCompat.Builder(app, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_check)
            .setContentTitle(L.teams.teamNotifier.whileYouWereAway)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify("team:away", ID, n) }
    }

    /**
     * The morning summary (Settings → Teams, off unless the user turns it on): within two hours after its time, once a
     * day, one quiet notification with what happened since the last one; nothing to say → nothing posted.
     */
    fun morningTick() {
        if (!TeamCore.attached) return
        val ms = TeamCore.company.value.morning
        if (!ms.on) return
        val app = runCatching { TeamCore.app }.getOrNull() ?: return
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val at = ai.antigem.data.teams.timers.RoutineSchedule.minuteOf(ms.at) ?: return
        if (nowMin < at || nowMin > at + 120) return
        val today = cal.get(java.util.Calendar.YEAR) * 10_000L + (cal.get(java.util.Calendar.MONTH) + 1) * 100 + cal.get(java.util.Calendar.DAY_OF_MONTH)
        val db = TeamCore.db
        if (db.seen("morning:day") == today) return
        db.setSeen("morning:day", today)
        val since = db.seen("morning:last").takeIf { it > 0 } ?: (System.currentTimeMillis() - 24 * 3_600_000L)
        db.setSeen("morning:last", System.currentTimeMillis())
        val done = db.tasks("status = ? AND doneAt > ?", arrayOf(ai.antigem.data.teams.TaskStatus.DONE, since.toString())).size
        val failed = db.tasks("status = ? AND updatedAt > ?", arrayOf(ai.antigem.data.teams.TaskStatus.FAILED, since.toString())).size
        val needs = ai.antigem.data.teams.safety.TeamNeeds.items.value.size
        val unread = TeamCore.chats().sumOf { TeamCore.unread(it) }
        val parts = listOfNotNull(
            done.takeIf { it > 0 }?.let { L.teams.teamNotifier.countTasksDone(it) },
            failed.takeIf { it > 0 }?.let { L.teams.teamNotifier.countTasksFailed(it) },
            needs.takeIf { it > 0 }?.let { L.teams.teamNotifier.valueNeedYou(it) },
            unread.takeIf { it > 0 }?.let { L.teams.teamNotifier.countUnreadMessages(it) }
        )
        if (parts.isEmpty() || !NotificationManagerCompat.from(app).areNotificationsEnabled()) return
        ensureChannel(app)
        val open = PendingIntent.getActivity(app, "team|morning".hashCode(), HomeLinks.intent(app, HomeLinks.Target.TeamNeeds),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(app, CH_UPDATES)
            .setSmallIcon(R.drawable.ic_notif_check)
            .setContentTitle(L.teams.teamNotifier.teamsThisMorning)
            .setContentText(parts.joinToString(" · "))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify("team:morning", ID, n) }
    }

    private fun ensureChannel(app: android.content.Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val sys = app.getSystemService(NotificationManager::class.java)
            if (sys != null && sys.getNotificationChannel(CH_NEEDS) == null) {
                sys.createNotificationChannel(NotificationChannel(CH_NEEDS, "Teams · needs you", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = L.teams.teamNotifier.aMembersWorkWaitsForYour
                })
            }
        }
        if (Build.VERSION.SDK_INT < 26) return
        val sys = app.getSystemService(NotificationManager::class.java) ?: return
        if (sys.getNotificationChannel(CH_UPDATES) == null) {
            sys.createNotificationChannel(NotificationChannel(CH_UPDATES, "Teams · updates", NotificationManager.IMPORTANCE_LOW).apply {
                description = L.teams.teamNotifier.morningSummaryAndRoutineResultsYou
            })
        }
        if (sys.getNotificationChannel(CH_MESSAGES) == null) {
            sys.createNotificationChannel(NotificationChannel(CH_MESSAGES, "Teams · messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = L.teams.teamNotifier.repliesFromTeamMembersToYou
            })
        }
    }
}
