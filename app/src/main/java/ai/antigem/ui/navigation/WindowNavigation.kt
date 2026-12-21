package ai.antigem.ui.navigation

import ai.antigem.AppViewMode
import ai.antigem.data.local.LocalTerminalManager
import ai.antigem.ui.agents.AgentStatusEntry
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.drawer.HistoryPaneState
import ai.antigem.ui.drawer.rememberHistoryPaneState
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.navigation.SettingsLaunch
import ai.antigem.ui.teams.TeamsEntry
import ai.antigem.ui.teams.TeamsNav
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.lifecycle.compose.LocalLifecycleOwner

internal val LocalWindowNavigation = staticCompositionLocalOf<WindowNavigation> { error("No navigation window") }
internal val LocalBranchActive = compositionLocalOf { true }

/** Keep a retained branch composed but give its nested callbacks no path to the activity. */
@Composable
internal fun BackBranch(active: Boolean, content: @Composable () -> Unit) {
    val enabled = LocalBranchActive.current && active
    val owner = LocalOnBackPressedDispatcherOwner.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val detached = remember(lifecycleOwner) {
        object : OnBackPressedDispatcherOwner {
            override val lifecycle = lifecycleOwner.lifecycle
            override val onBackPressedDispatcher = OnBackPressedDispatcher()
        }
    }
    CompositionLocalProvider(
        LocalBranchActive provides enabled,
        LocalOnBackPressedDispatcherOwner provides (if (enabled && owner != null) owner else detached),
        content = content
    )
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun PaneBox(active: Boolean, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    BackBranch(active) {
        Box(modifier.focusProperties {
            onEnter = { if (!active) cancelFocusChange() }
        }, content = content)
    }
}

/** Not saved. All operations address one window and its existing pane instances. */
internal class WindowNavigation(
    val history: WindowHistory,
    val drawer: HistoryPaneState,
    private val vm: ChatViewModel,
    private val beforeLeave: (AppViewMode) -> Unit,
    private val rootBack: () -> Unit,
) {
    val preview = BackPreview()
    var agentStatuses by mutableStateOf<List<AgentStatusEntry>>(emptyList())
    var prepareHome by mutableStateOf(false)
    var installed by mutableStateOf<Boolean?>(null)
    var chatScale by mutableFloatStateOf(1f)
    val pane get() = history.pane
    val visitId get() = history.top.id

    private fun leaving() {
        val mode = history.activeMode ?: return
        if (mode == AppViewMode.CHAT) {
            val top = history.top
            top.drawerOpen = drawer.revealed
            top.anchor = if (top.drawerOpen) DrawerAnchor(drawer) else null
            vm.currentConversation.value?.let {
                top.unsent = vm.unsentVisit(it)
                top.sharedDraft = it.id == vm.newChatDraftId.value
                top.chat = ChatTarget(it.id, it.agent, if (history.floating) null else TeamsNav.mainChatId.value)
            }
        }
        beforeLeave(mode)
    }

    fun open(mode: AppViewMode, teams: TeamsEntry? = null, chat: ChatTarget? = null) {
        val id = visitId
        if (history.activeMode == AppViewMode.CHAT && mode == AppViewMode.CHAT && chat != null) {
            val current = vm.currentConversation.value
            if (current?.id == chat.id && current.agent == chat.agent && TeamsNav.mainChatId.value == null) return
        }
        if (history.activeMode != mode || chat != null) leaving()
        history.push(mode, chat, teams)
        if (id == visitId) return
        if (mode == AppViewMode.CHAT && chat != null) {
            if (!history.floating) TeamsNav.closeMainChat()
            drawer.closeForChat()
            vm.openChatFromOutside(chat.id, chat.agent)
        }
    }

    fun openChatLink(target: ChatTarget) {
        if (history.activeMode == AppViewMode.CHAT && !history.hasCaller && vm.currentConversation.value == null) {
            history.top.chat = target
            vm.openChatFromOutside(target.id, target.agent)
        } else open(AppViewMode.CHAT, chat = target)
    }

    fun dsh(page: ai.antigem.ui.dsh.DshSettingsPage?) {
        if (page == null) settings(SettingsSection.DSH)
        else settings(SettingsLaunch(ai.antigem.ui.settings.navigation.SettingsRoute.Dsh(page)))
    }

    fun kiro(page: ai.antigem.ui.kiro.KiroSettingsPage?) {
        if (page == null) settings(SettingsSection.KIRO)
        else settings(SettingsLaunch(ai.antigem.ui.settings.navigation.SettingsRoute.Kiro(page)))
    }

    fun settings(section: SettingsSection) = settings(SettingsLaunch(section))

    fun settings(launch: SettingsLaunch, fromDrawer: Boolean = false) {
        if (history.activeMode == AppViewMode.TERMINAL) {
            history.top.terminalSessionId = LocalTerminalManager.activeSessionId.value
        }
        if (!history.top.isSettings) leaving()
        history.settings(launch, fromDrawer)
    }

    fun back(expected: Long) {
        if (visitId != expected) return
        if (!history.hasCaller) {
            rootBack()
            return
        }
        leaving()
        if (!history.pop(expected)) return
        val restored = history.top
        // A Terminal launched over Settings can change tabs. Only restore a live
        // caller on the final pop, never during a preview or while still covered.
        if (!restored.isSettings && restored.pane == AppViewMode.TERMINAL) {
            val tab = restored.terminalSessionId
            restored.terminalSessionId = null
            if (tab != null && tab != LocalTerminalManager.activeSessionId.value &&
                LocalTerminalManager.sessions.value.any { it.id == tab }) LocalTerminalManager.selectSession(tab)
        }
        if (restored.pane == AppViewMode.CHAT) {
            val chat = history.chatVisit ?: return
            val target = chat.chat
            if (target != null) {
                if (!history.floating) {
                    if (target.team != null) TeamsNav.openChatInMain(target.team) else TeamsNav.closeMainChat()
                }
                vm.restoreVisitedChat(target.id, target.agent, chat.unsent, chat.sharedDraft)
            }
            if (chat.drawerOpen) {
                chat.anchor?.restore(drawer)
                if (!drawer.revealed) drawer.show()
            }
            if (!chat.drawerOpen && drawer.revealed) drawer.closeForChat()
        }
    }
}

@Composable
internal fun rememberWindowNavigation(
    history: WindowHistory,
    vm: ChatViewModel,
    onRoot: () -> Unit,
    onLeave: (AppViewMode) -> Unit = {}
): WindowNavigation {
    val drawer = rememberHistoryPaneState()
    val leave by rememberUpdatedState(onLeave)
    val root by rememberUpdatedState(onRoot)
    return remember(history, vm, drawer) {
        WindowNavigation(history, drawer, vm, { leave(it) }, { root() })
    }
}

@Composable
internal fun WindowBack(nav: WindowNavigation, covered: Boolean) {
    val id = nav.visitId
    PredictiveBackHandler(enabled = !covered && !nav.history.top.isSettings) { events ->
        // Cancellation aborts collection. Never commit a gesture to a newly revealed visit.
        nav.preview.track(events, nav.history, id)
        if (!nav.history.top.isSettings) nav.back(id)
    }
}
