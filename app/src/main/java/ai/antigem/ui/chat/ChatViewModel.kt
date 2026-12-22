package ai.antigem.ui.chat

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ai.antigem.data.agent.queue.*
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.afterCommandDelay
import ai.antigem.data.context.GlobalContext
import ai.antigem.data.context.PromptVariables
import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyHubClient
import ai.antigem.data.remote.AntiGemGuide
import ai.antigem.data.remote.PromptExpansion
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ModelQuota
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import ai.antigem.ui.components.SharedConversationData
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.ui.components.label
import ai.antigem.ui.components.archiveTitle
import ai.antigem.ui.components.stageSharedChat
import ai.antigem.data.security.UserConfirm
import java.io.File
import okio.buffer
import okio.source
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import android.util.Log
import org.json.JSONObject
import java.util.UUID
import ai.antigem.i18n.L
import ai.antigem.ui.settings.navigation.SettingsLaunch

data class PendingToolApproval(
    val toolCall: ai.antigem.domain.model.ToolCall,
    val messageId: String
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    val authPreferences = AuthPreferences(application)
    private val authPrefs get() = authPreferences
    private val store = ai.antigem.data.agent.ChatSessionStore()
    val agyBackend: ai.antigem.data.agent.agy.AgyChatBackend = ai.antigem.data.agent.agy.AgyChatBackend(
        application = application,
        backendScope = viewModelScope,
        authPrefs = authPrefs,
        store = store,
        isNetworkConnectedProvider = { isNetworkConnected() },
        onHubOnline = { loadMcpServers() },
        // long tool outputs as previews (read whole when a card is opened), as for the other agents below
        toolPreviews = true
    )
    private val mcpManager = ai.antigem.data.agent.agy.AgyMcpManager(viewModelScope, agyBackend.agyHubClient, application)
    private val pluginsManager = ai.antigem.data.agent.agy.AgyPluginsManager(viewModelScope, agyBackend.agyHubClient, store, mcpManager)
    private val securityManager = ai.antigem.data.agent.agy.AgySecuritySettingsManager(viewModelScope, agyBackend.agyHubClient, authPrefs, store)
    private val agyHubClient get() = agyBackend.agyHubClient
    private val agyBridgeService get() = agyBackend.agyBridgeService

    // ==================== AGENT ROUTING (Antigravity / Claude Code) ====================

    val claudePrefs = ai.antigem.data.agent.claude.ClaudePreferences(application)
    private val claudeClient = ai.antigem.data.agent.claude.ClaudeBridgeClient()
    // the chat screen's Claude chats come with previews of big tool outputs (read whole when a card is opened)
    val claudeBackend = ai.antigem.data.agent.claude.ClaudeChatBackend(application, viewModelScope, store, claudePrefs, claudeClient, toolPreviews = true)
    /** Claude account: sign-in state, plan usage, login / logout. */
    val claudeAccount = ai.antigem.data.agent.claude.ClaudeAccountManager(viewModelScope, claudeClient)
    /** Claude configuration: settings.json, permission rules, MCP, plugins, memory, CLI install. */
    val claudeConfig = ai.antigem.data.agent.claude.ClaudeConfigManager(viewModelScope, claudeClient)
    /** Dictation for Claude chats (Claude's speech-to-text through the bridge). */
    val claudeVoice = ai.antigem.data.agent.claude.ClaudeVoiceTranscriber(claudeClient) { claudePrefs.voiceLanguage.value }

    /** OpenCode: one `opencode serve` on the bridge for all its chats (any provider, OpenAI-compatible ones included). */
    val openCodePrefs = ai.antigem.data.agent.opencode.OpenCodePreferences(application)
    val openCodeBackend = ai.antigem.data.agent.opencode.OpenCodeChatBackend(application, viewModelScope, store, openCodePrefs, toolPreviews = true)

    /** Codex: one `codex app-server` on the bridge for all its chats (OpenAI's Codex CLI, ChatGPT sign-in). */
    val codexPrefs = ai.antigem.data.agent.codex.CodexPreferences(application)
    val codexBackend = ai.antigem.data.agent.codex.androidCodexBackend(application, viewModelScope, store, codexPrefs, toolPreviews = true)
    /** Dictation for Codex chats: the phone's own speech recognizer, in the device's language (Codex has none of its own). */
    val codexVoice = ai.antigem.data.jarvis.AndroidSpeechTranscriber(application) { java.util.Locale.getDefault().toLanguageTag() }

    /** Local: on-device models run by the app (LiteRT-LM), plain chat without tools or app context. */
    val localBackend = ai.antigem.data.agent.local.LocalChatBackend(application, viewModelScope, store)

    /** DeepSeek Harness: one `dsh` on the bridge for all its chats (installed by the bridge; any provider, custom ones too). */
    val dshPrefs = ai.antigem.data.agent.dsh.DshPreferences(application)
    val dshBackend = ai.antigem.data.agent.dsh.DshChatBackend(application, viewModelScope, store, dshPrefs, toolPreviews = true)

    /** Kiro: one `kiro-cli acp` on the bridge for all its chats (installed and signed in through the bridge). */
    val kiroPrefs = ai.antigem.data.agent.kiro.KiroPreferences(application)
    val kiroBackend = ai.antigem.data.agent.kiro.KiroChatBackend(application, viewModelScope, store, kiroPrefs)

    /** Agent of the conversation on screen; chat actions go to that agent's backend. */
    val activeAgent: StateFlow<AgentKind> = store.activeAgent(viewModelScope, AgentKind.AGY)

    init {
        // chats opened before show their kept newest part at once while their agent loads them (see messages)
        ChatTails.init(application)
        // an opened card whose output came cut (a preview, an Antigravity step without its detail): the open chat's
        // agent reads it whole
        ai.antigem.domain.model.ToolDetailRequests.handler = { tc -> backendOf(store.currentConversation.value?.agent).requestToolDetail(tc) }
        // the open chat's agent, for the crash report (only when it changes)
        viewModelScope.launch {
            store.currentConversation.map { it?.agent?.name ?: "none" }.distinctUntilChanged()
                .collect { ai.antigem.crash.CrashBreadcrumbs.chatAgent = it }
        }
    }

    private val isClaudeActive get() = store.currentConversation.value?.agent == AgentKind.CLAUDE
    private val isOpenCodeActive get() = store.currentConversation.value?.agent == AgentKind.OPENCODE
    private val isCodexActive get() = store.currentConversation.value?.agent == AgentKind.CODEX
    private val isLocalActive get() = store.currentConversation.value?.agent == AgentKind.LOCAL
    private val isDshActive get() = store.currentConversation.value?.agent == AgentKind.DSH
    private val isKiroActive get() = store.currentConversation.value?.agent == AgentKind.KIRO

    /** Agent used for new chats, picked on the empty chat screen (remembered). */
    val newChatAgent: StateFlow<AgentKind> = claudePrefs.newChatAgent

    private val agentPrefs = ai.antigem.data.agent.AgentPreferences(application)
    /** Agents the app runs (Antigravity only until the user chooses). */
    val enabledAgents: StateFlow<Set<AgentKind>> = agentPrefs.enabled
    /** The first-launch agent choice was made. */
    val hasChosenAgents: StateFlow<Boolean> = agentPrefs.hasChosen

    private val _isApplyingAgents = MutableStateFlow(false)
    /** The bridge is restarting for a new agent selection. */
    val isApplyingAgents: StateFlow<Boolean> = _isApplyingAgents.asStateFlow()

    private val isClaudeEnabled get() = AgentKind.CLAUDE in enabledAgents.value
    private val isOpenCodeEnabled get() = AgentKind.OPENCODE in enabledAgents.value
    private val isCodexEnabled get() = AgentKind.CODEX in enabledAgents.value
    private val isLocalEnabled get() = AgentKind.LOCAL in enabledAgents.value
    private val isDshEnabled get() = AgentKind.DSH in enabledAgents.value
    private val isKiroEnabled get() = AgentKind.KIRO in enabledAgents.value

    /**
     * Applies an agent selection: saves it, starts / stops Claude Code in the app, leaves a chat of a disabled
     * agent, and restarts the bridge when its flags change (a disabled agent never runs there).
     */
    fun applyAgents(agents: Set<AgentKind>) {
        if (agents.isEmpty()) return
        val before = enabledAgents.value
        val firstChoice = !hasChosenAgents.value
        agentPrefs.setEnabled(agents)
        if (newChatAgent.value !in agents) claudePrefs.setNewChatAgent(if (AgentKind.AGY in agents) AgentKind.AGY else agents.first())
        if (AgentKind.CLAUDE in agents) {
            claudeBackend.start()
            claudeAccount.refreshStatus()
        } else {
            claudeBackend.stop()
        }
        if (AgentKind.OPENCODE in agents) openCodeBackend.start() else openCodeBackend.stop()
        if (AgentKind.CODEX in agents) codexBackend.start() else codexBackend.stop()
        if (AgentKind.LOCAL in agents) localBackend.start() else localBackend.stop()
        if (AgentKind.DSH in agents) dshBackend.start() else dshBackend.stop()
        if (AgentKind.KIRO in agents) kiroBackend.start() else kiroBackend.stop()
        val cur = store.currentConversation.value
        if (cur == null || cur.agent !in agents) startNewChat()
        if (firstChoice) {
            // first launch: the server waited for this choice and now starts with it. If something started it already
            // (with the default agents, i.e. Antigravity only), restart it so the chosen agents run.
            val server = ai.antigem.data.local.LocalServerManager
            val alreadyUp = server.status.value.let {
                it is ai.antigem.data.local.LocalServerStatus.Running || it is ai.antigem.data.local.LocalServerStatus.Starting
            }
            if (alreadyUp && !ai.antigem.data.preferences.AuthPreferences.currentRemoteMode) {
                server.startServer(getApplication(), forceRestart = true)
            } else {
                server.autoStartOnAppLaunch(getApplication())
            }
        } else if (before - AgentKind.LOCAL != agents - AgentKind.LOCAL) {
            // (the Local agent runs in the app, not on the server: turning it on or off needs no restart)
            // stop the server completely, then restart the app: it starts the server again with the new agents
            viewModelScope.launch {
                _isApplyingAgents.value = true
                runCatching { ai.antigem.data.local.LocalServerManager.stopServerCompletely() }
                val app = getApplication<Application>()
                app.packageManager.getLaunchIntentForPackage(app.packageName)?.component?.let { component ->
                    app.startActivity(android.content.Intent.makeRestartActivityTask(component))
                }
                Runtime.getRuntime().exit(0)
            }
        }
    }

    private val noQuotas = MutableStateFlow<List<ModelQuota>>(emptyList())
    private val alwaysFalse = MutableStateFlow(false)

    private fun <T> byAgent(agy: StateFlow<T>, claude: StateFlow<T>, openCode: StateFlow<T>, codex: StateFlow<T>, local: StateFlow<T>, dsh: StateFlow<T>, kiro: StateFlow<T>): StateFlow<T> =
        combine(
            store.currentConversation,
            combine(
                combine(combine(agy, claude, openCode, codex, local) { a, c, o, x, l -> listOf(a, c, o, x, l) }, dsh) { list, d -> list + d },
                kiro
            ) { list, k -> list + k }
        ) { conv, v ->
            when (conv?.agent) {
                AgentKind.CLAUDE -> v[1]
                AgentKind.OPENCODE -> v[2]
                AgentKind.CODEX -> v[3]
                AgentKind.LOCAL -> v[4]
                AgentKind.DSH -> v[5]
                AgentKind.KIRO -> v[6]
                else -> v[0]
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, agy.value)

    private val noQueued = MutableStateFlow<List<ai.antigem.domain.model.QueuedMessage>>(emptyList())

    private fun agentOf(conversationId: String): AgentKind =
        allConversations.value.find { it.id == conversationId }?.agent
            ?: store.currentConversation.value?.takeIf { it.id == conversationId }?.agent
            ?: AgentKind.AGY

    private fun claudeNotSupported(action: String) {
        ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.actionIsNotAvailableInClaude(action), ai.antigem.ui.components.ChatToastType.INFO)
    }

    private fun openCodeNotSupported(action: String) {
        ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.actionIsNotAvailableInOpencode(action), ai.antigem.ui.components.ChatToastType.INFO)
    }

    private fun dshNotSupported(action: String) {
        ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.actionIsNotAvailableInDeepseek(action), ai.antigem.ui.components.ChatToastType.INFO)
    }

    private fun kiroNotSupported(action: String) {
        ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.actionIsNotAvailableInKiro(action), ai.antigem.ui.components.ChatToastType.INFO)
    }

    private fun codexNotSupported(action: String) {
        ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.actionIsNotAvailableInCodex(action), ai.antigem.ui.components.ChatToastType.INFO)
    }

    /** Returns true when the fresh chat on screen was started again with [agent] (a new chat id: the screen moves the typed text along). */
    fun setNewChatAgent(agent: AgentKind): Boolean {
        val cur = store.currentConversation.value
        val teams = ai.antigem.data.teams.TeamCore
        val linked = cur?.let { teams.pending.value[it.id] }
        if (linked != null && agent == AgentKind.LOCAL) {
            ai.antigem.ui.teams.TeamsNav.showUnsupportedAgent()
            return false
        }
        claudePrefs.setNewChatAgent(agent)
        val isFreshChat = cur == null || cur.isEmptyDraft(messages.value, dmHandoff.value)
        if (isFreshChat && cur?.agent != agent) {
            startNewChat(useSharedDraft = cur == null || cur.id == store.newChatDraftId.value)
            if (linked != null) {
                teams.unlinkEmptyChat(cur.id)
                store.currentConversation.value?.takeIf { it.agent == agent }?.let { teams.linkEmptyChat(it.id, linked) }
            }
            return true
        }
        return false
    }

    // ==================== ANTIGRAVITY (AGY) — delegated to data/agent/agy ====================

    val systemConnectionState = agyBackend.systemConnectionState
    val hubStatus = agyBackend.hubStatus
    val trajectoryEngine = agyBackend.trajectoryEngine
    val speechManager = agyBackend.speechManager
    val hasReceivedInitialSync = agyBackend.hasReceivedInitialSync
    val isConversationsLoading = agyBackend.isConversationsLoading
    val artifacts = agyBackend.artifacts
    val pendingApprovals = agyBackend.pendingApprovals
    val isStreaming = byAgent(agyBackend.isStreaming, claudeBackend.isStreaming, openCodeBackend.isStreaming, codexBackend.isStreaming, localBackend.isStreaming, dshBackend.isStreaming, kiroBackend.isStreaming)
    val availableModels = byAgent(agyBackend.availableModels, claudeBackend.availableModels, openCodeBackend.availableModels, codexBackend.availableModels, localBackend.availableModels, dshBackend.availableModels, kiroBackend.availableModels)
    val enabledModelIds = agyBackend.enabledModelIds
    val enabledModels = byAgent(agyBackend.enabledModels, claudeBackend.availableModels, openCodeBackend.availableModels, codexBackend.availableModels, localBackend.availableModels, dshBackend.availableModels, kiroBackend.availableModels)
    val isRefreshingModels = byAgent(agyBackend.isRefreshingModels, claudeBackend.isRefreshingModels, openCodeBackend.isRefreshingModels, codexBackend.isRefreshingModels, localBackend.isRefreshingModels, dshBackend.isRefreshingModels, kiroBackend.isRefreshingModels)
    val selectedModelId = byAgent(agyBackend.selectedModelId, claudeBackend.selectedModelId, openCodeBackend.selectedModelId, codexBackend.selectedModelId, localBackend.selectedModelId, dshBackend.selectedModelId, kiroBackend.selectedModelId)
    val preferredModelName = agyBackend.preferredModelName
    /**
     * Claude's plan limits as the model pill's quota: the 5-hour limit, or the weekly one (the user's choice in the
     * model sheet). A model with its own weekly share (Fable) shows the tighter of its share and the all-models limit.
     */
    private val claudeQuotas: StateFlow<List<ModelQuota>> =
        combine(
            claudeBackend.selectedModelId,
            claudeBackend.rateLimits,
            claudeAccount.usage,
            ai.antigem.domain.model.ModelGroupPrefs.overrides(ai.antigem.domain.model.QuotaAgent.CLAUDE),
            ai.antigem.domain.model.ModelGroupPrefs.pillWindow(ai.antigem.domain.model.QuotaAgent.CLAUDE)
        ) { modelId, live, usage, overrides, pill ->
            // plan limits belong to Claude's own models; a custom provider's model has none
            if (ai.antigem.data.agent.claude.ClaudeChatBackend.providerOf(modelId).isNotEmpty()) return@combine emptyList()
            val groups = ai.antigem.data.agent.claude.ClaudeQuotaGroups.groups(usage, live)
            val group = ai.antigem.data.agent.claude.ClaudeQuotaGroups.groupOf(modelId, claudeBackend.modelLabel(modelId), groups, overrides)
            listOfNotNull(group?.toModelQuota(modelId, pill))
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Codex's plan limits as the model pill's quota (the account's limits apply to every model). */
    private val codexQuotas: StateFlow<List<ModelQuota>> = combine(codexBackend.selectedModelId, codexBackend.rateLimits) { modelId, limits ->
        val primary = limits?.primary ?: return@combine emptyList()
        fun countdown(resetsAt: Long?): String? = resetsAt?.let { s ->
            val left = s * 1000 - System.currentTimeMillis()
            when {
                left <= 0 -> "now"
                left >= 48 * 3_600_000L -> "${left / 86_400_000L}d"
                left >= 3_600_000L -> L.chat.viewModel.valueHValue2M(left / 3_600_000L, (left % 3_600_000L) / 60_000L)
                else -> "${left / 60_000L}m"
            }
        }
        val secondary = limits.secondary
        listOf(
            ModelQuota(
                modelId = modelId,
                remainingFraction = (1f - (primary.usedPercent / 100.0).toFloat()).coerceIn(0f, 1f),
                usedPercentage = "${primary.usedPercent.toInt()}%",
                resetCountdown = countdown(primary.resetsAt),
                weeklyRemainingFraction = secondary?.let { (1f - (it.usedPercent / 100.0).toFloat()).coerceIn(0f, 1f) },
                weeklyUsedPercentage = secondary?.let { "${it.usedPercent.toInt()}%" },
                weeklyResetCountdown = secondary?.let { countdown(it.resetsAt) }
            )
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val quotas = byAgent(agyBackend.quotas, claudeQuotas, noQuotas, codexQuotas, noQuotas, noQuotas, noQuotas)
    val quotaSummary = agyBackend.quotaSummary
    /** The open chat's agent is loading it (its own flag; the screen reads [isLoadingConversation], made with the messages). */
    private val agentLoading = byAgent(agyBackend.isLoadingConversation, claudeBackend.isLoadingConversation, openCodeBackend.isLoadingConversation, codexBackend.isLoadingConversation, localBackend.isLoadingConversation, dshBackend.isLoadingConversation, kiroBackend.isLoadingConversation)
    fun setModelEnabled(modelId: String, isEnabled: Boolean) = agyBackend.setModelEnabled(modelId, isEnabled)
    fun enableAllModels() = agyBackend.enableAllModels()
    val bridgeStatusMessage = agyBackend.bridgeStatusMessage
    val isServerOnline = agyBackend.isServerOnline
    val isReconnecting = agyBackend.isReconnecting
    val isBridgeOnline = agyBackend.isBridgeOnline
    fun checkBridgeHealth() = agyBackend.checkBridgeHealth()
    val agyAuthInfo = agyBackend.agyAuthInfo
    val isAuthBusy = agyBackend.isAuthBusy
    val authFeedbackMessage = agyBackend.authFeedbackMessage
    val pendingLoginUrl = agyBackend.pendingLoginUrl
    fun clearPendingLoginUrl() = agyBackend.clearPendingLoginUrl()
    val agyLoginIssue = agyBackend.agyLoginIssue
    fun clearAgyLoginIssue() = agyBackend.clearAgyLoginIssue()
    fun onDrawerOpened() = agyBackend.onDrawerOpened()
    fun cancelAgyLogin() = agyBackend.cancelAgyLogin()
    fun checkAgyAuthStatus(userInitiated: Boolean = false) = agyBackend.checkAgyAuthStatus(userInitiated)
    fun loginToAgyHub(force: Boolean = false) = agyBackend.loginToAgyHub(force)
    fun logoutFromAgyHub() = agyBackend.logoutFromAgyHub()
    val activeInstances = agyBackend.activeInstances
    /** An Antigravity voice call is on (it keeps the screen on, minimized too). */
    private val voiceCallActive = ai.antigem.data.voice.AgyVoiceCall.state.map { it.active }.distinctUntilChanged()
    /**
     * Keeps the screen on: an Antigravity voice call is on, an Antigravity chat or task is working, a Claude Code chat is working (the one on screen, or
     * any other the session list shows as running), a Jarvis task runs, or Jarvis' keep-screen-on setting asks for it.
     */
    val isAnyGenerationOrTaskActive: StateFlow<Boolean> = combine(
        agyBackend.isAnyGenerationOrTaskActive,
        claudeBackend.isCurrentChatActivelyRunning,
        claudeBackend.conversations,
        combine(
            ai.antigem.data.jarvis.JarvisController.keepScreenAwake, openCodeBackend.isCurrentChatActivelyRunning, openCodeBackend.conversations,
            codexBackend.isCurrentChatActivelyRunning, codexBackend.conversations
        ) { j, ocTurn, ocChats, cxTurn, cxChats ->
            j || ocTurn || ocChats.any { it.isRunning } || cxTurn || cxChats.any { it.isRunning }
        },
        ai.antigem.data.jarvis.JarvisTasks.anyActive
    ) { agy, claudeTurn, claudeChats, jarvisOrOpenCode, tasks ->
        agy || claudeTurn || claudeChats.any { it.isRunning } || jarvisOrOpenCode || tasks
    }.combine(combine(dshBackend.isCurrentChatActivelyRunning, dshBackend.conversations) { turn, chats -> turn || chats.any { it.isRunning } }) { work, dsh -> work || dsh }
        .combine(combine(kiroBackend.isCurrentChatActivelyRunning, kiroBackend.conversations) { turn, chats -> turn || chats.any { it.isRunning } }) { work, kiro -> work || kiro }
        .combine(voiceCallActive) { work, call -> work || call }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Why the screen is kept on, one line per cause (same conditions as [isAnyGenerationOrTaskActive]); shown when
     * the screen-on icon in the chat bar is tapped.
     */
    val screenAwakeReasons: StateFlow<List<String>> = combine(
        combine(agyBackend.conversations, agyBackend.activeInstances, ::Pair),
        combine(claudeBackend.isCurrentChatActivelyRunning, claudeBackend.currentConversation, ::Pair),
        claudeBackend.conversations,
        ai.antigem.data.jarvis.JarvisController.keepScreenAwake,
        ai.antigem.data.jarvis.JarvisTasks.anyActive
    ) { (agyChats, instances), (claudeTurn, current), claudeChats, jarvis, tasks ->
        fun names(titles: List<String>): String {
            val shown = titles.map { "“${it.ifBlank { "Untitled chat" }.take(40)}”" }.take(2).joinToString(", ")
            return if (titles.size > 2) L.chat.viewModel.shownAndValueMore(shown, titles.size - 2) else shown
        }
        buildList {
            val agyWorking = agyChats.filter { it.isRunning }
            val agyBackground = agyChats.filter { !it.isRunning && (it.notFullyIdle || it.hasActivity) }
            if (agyWorking.isNotEmpty()) add(L.chat.viewModel.antigravityIsWorkingInNames(names(agyWorking.map { it.title })))
            if (agyBackground.isNotEmpty()) add(L.chat.viewModel.antigravityHasBackgroundWorkInNames(names(agyBackground.map { it.title })))
            val listed = (agyWorking + agyBackground).map { it.id }.toSet()
            val otherInstances = instances.count { it.conversationId !in listed }
            if (otherInstances > 0) add(if (otherInstances == 1) L.chat.viewModel.anAntigravityInstanceIsRunning else L.chat.viewModel.otherinstancesAntigravityInstancesAre(otherInstances))
            val claudeOpen = current?.takeIf { claudeTurn && it.agent == AgentKind.CLAUDE }
            if (claudeOpen != null) add(L.chat.viewModel.claudeIsReplyingInNames(names(listOf(claudeOpen.title))))
            val claudeOthers = claudeChats.filter { it.isRunning && it.id != claudeOpen?.id }
            if (claudeOthers.isNotEmpty()) add(L.chat.viewModel.claudeIsWorkingInNames(names(claudeOthers.map { it.title })))
            if (claudeTurn && claudeOpen == null && claudeOthers.isEmpty()) add(L.chat.viewModel.claudeIsReplying)
            val openCodeChats = openCodeBackend.conversations.value.filter { it.isRunning }
            if (openCodeChats.isNotEmpty()) add(L.chat.viewModel.opencodeIsWorkingInNames(names(openCodeChats.map { it.title })))
            else if (openCodeBackend.isCurrentChatActivelyRunning.value) add(L.chat.viewModel.opencodeIsReplying)
            val codexChats = codexBackend.conversations.value.filter { it.isRunning }
            if (codexChats.isNotEmpty()) add(L.chat.viewModel.codexIsWorkingInNames(names(codexChats.map { it.title })))
            else if (codexBackend.isCurrentChatActivelyRunning.value) add(L.chat.viewModel.codexIsReplying)
            val dshChats = dshBackend.conversations.value.filter { it.isRunning }
            if (dshChats.isNotEmpty()) add(L.chat.viewModel.deepseekHarnessIsWorkingInNames(names(dshChats.map { it.title })))
            else if (dshBackend.isCurrentChatActivelyRunning.value) add(L.chat.viewModel.deepseekHarnessIsReplying)
            if (tasks) add(L.chat.viewModel.aJarvisTaskIsRunning)
            if (jarvis) add(
                when (ai.antigem.data.jarvis.JarvisPreferences.keepScreenOn.value) {
                    "active" -> L.chat.viewModel.jarvisIsActiveJarvisSettingKeep
                    else -> L.chat.viewModel.jarvisIsOnJarvisSettingKeep
                }
            )
        }
    }.combine(combine(kiroBackend.conversations, kiroBackend.isCurrentChatActivelyRunning) { chats, turn -> chats.filter { it.isRunning } to turn }) { reasons, (kiroChats, kiroTurn) ->
        when {
            kiroChats.isNotEmpty() -> {
                val shown = kiroChats.map { "“${it.title.ifBlank { "Untitled chat" }.take(40)}”" }.take(2).joinToString(", ")
                val names = if (kiroChats.size > 2) L.chat.viewModel.shownAndValueMore(shown, kiroChats.size - 2) else shown
                reasons + L.chat.viewModel.kiroIsWorkingInNames(names)
            }
            kiroTurn -> reasons + L.chat.viewModel.kiroIsReplying
            else -> reasons
        }
    }.combine(voiceCallActive) { reasons, call -> if (call) listOf(L.chat.viewModel.aVoiceCallWithAntigravityIs) + reasons else reasons }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val isCurrentChatActivelyRunning = byAgent(agyBackend.isCurrentChatActivelyRunning, claudeBackend.isCurrentChatActivelyRunning, openCodeBackend.isCurrentChatActivelyRunning, codexBackend.isCurrentChatActivelyRunning, localBackend.isStreaming, dshBackend.isCurrentChatActivelyRunning, kiroBackend.isCurrentChatActivelyRunning)
    val isCurrentChatBackgroundActive = byAgent(agyBackend.isCurrentChatBackgroundActive, alwaysFalse, alwaysFalse, alwaysFalse, alwaysFalse, alwaysFalse, alwaysFalse)
    val connectionState = agyBackend.connectionState
    fun refreshActiveInstances() = agyBackend.refreshActiveInstances()
    fun terminateInstance(conversationId: String) = agyBackend.terminateInstance(conversationId)
    fun syncAgyConversations(force: Boolean = false) = agyBackend.syncAgyConversations(force)
    fun retryConnections() {
        agyBackend.retryConnections()
        if (isClaudeActive) claudeBackend.retryConnections()
        if (isOpenCodeEnabled) openCodeBackend.retryConnections()
        if (isCodexEnabled) codexBackend.retryConnections()
        if (isLocalEnabled) localBackend.retryConnections()
        if (isDshEnabled) dshBackend.retryConnections()
        if (isKiroEnabled) kiroBackend.retryConnections()
    }
    fun onAppForegrounded() {
        agyBackend.onAppForegrounded()
        if (isClaudeEnabled) {
            claudeBackend.onAppForegrounded()
            // the CLI may have been installed or signed in from a terminal meanwhile
            if (claudeAccount.state.value != ai.antigem.data.agent.claude.ClaudeStatus.READY) claudeAccount.refreshStatus()
            // back after a while: the login may have expired meanwhile, which `auth status` alone does not notice
            else if (System.currentTimeMillis() - claudeAccount.usageUpdatedAt.value > 30 * 60_000L)
                claudeAccount.refreshUsage(force = true, recheckSignIn = true)
        }
        if (isOpenCodeEnabled) openCodeBackend.onAppForegrounded()
        if (isCodexEnabled) codexBackend.onAppForegrounded()
        if (isLocalEnabled) localBackend.onAppForegrounded()
        if (isDshEnabled) dshBackend.onAppForegrounded()
        if (isKiroEnabled) kiroBackend.onAppForegrounded()
    }
    fun onProjectChanged(projectPath: String) = agyBackend.onProjectChanged(projectPath)
    fun onUserStartedTyping() {
        agyBackend.onUserStartedTyping()
        // a new dsh chat starts dsh only once something is typed (~300 MB while it runs)
        if (isDshActive) dshBackend.warmUp()
        if (isKiroActive) kiroBackend.warmUp()
    }
    fun startNewChat(useSharedDraft: Boolean = true) = startNewChat(
        newChatAgent.value.takeIf { it in enabledAgents.value }
            ?: if (AgentKind.AGY in enabledAgents.value) AgentKind.AGY else enabledAgents.value.firstOrNull() ?: AgentKind.AGY,
        useSharedDraft = useSharedDraft
    )

    /** New chat with [agent] (e.g. `/clear` in a Claude chat), without changing the new-chat default. */
    fun startNewChat(agent: AgentKind, useSharedDraft: Boolean = false) =
        attachNewChat(agent, useSharedDraft, null)

    private fun attachNewChat(agent: AgentKind, useSharedDraft: Boolean, draft: Conversation?) {
        _dmHandoff.value = null
        flushMemoryWait()
        when (agent) {
            AgentKind.CLAUDE -> {
                agyBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                claudeBackend.startNewChat(draft)
            }
            AgentKind.OPENCODE -> {
                agyBackend.detach()
                claudeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                openCodeBackend.startNewChat(draft)
            }
            AgentKind.CODEX -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                codexBackend.startNewChat(draft)
            }
            AgentKind.LOCAL -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                localBackend.startNewChat(draft)
            }
            AgentKind.DSH -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                kiroBackend.detach()
                dshBackend.startNewChat(draft)
            }
            AgentKind.KIRO -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.startNewChat(draft)
            }
            AgentKind.AGY -> {
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                agyBackend.startNewChat(draft)
            }
        }
        store.newChatDraftId.value = if (useSharedDraft) currentConversation.value?.id else null
    }
    /** [agent]: the chat's agent when the caller knows it (a home-screen link: the chat list may not be loaded yet). */
    fun selectConversation(id: String, agent: AgentKind = agentOf(id)) {
        if (dmHandoff.value?.nativeId != id) _dmHandoff.value = null
        ChatPerf.tap(id, agent.name)
        flushMemoryWait()
        store.newChatDraftId.compareAndSet(id, null)
        when (agent) {
            AgentKind.CLAUDE -> {
                agyBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                claudeBackend.selectConversation(id)
            }
            AgentKind.OPENCODE -> {
                agyBackend.detach()
                claudeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                openCodeBackend.selectConversation(id)
            }
            AgentKind.CODEX -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                codexBackend.selectConversation(id)
            }
            AgentKind.LOCAL -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                localBackend.selectConversation(id)
            }
            AgentKind.DSH -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                kiroBackend.detach()
                dshBackend.selectConversation(id)
            }
            AgentKind.KIRO -> {
                agyBackend.detach()
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.selectConversation(id)
            }
            AgentKind.AGY -> {
                claudeBackend.detach()
                openCodeBackend.detach()
                codexBackend.detach()
                localBackend.detach()
                dshBackend.detach()
                kiroBackend.detach()
                agyBackend.selectConversation(id)
            }
        }
    }

    private val _dmHandoff = MutableStateFlow<TeamDmHandoff?>(null)
    internal val dmHandoff = _dmHandoff.asStateFlow()

    /** Called synchronously, before sendMessage clears the draft and attachments. */
    internal fun beginTeamDm(chat: Conversation, text: String, fromComposer: Boolean): String {
        val prompt = ChatMessage(conversationId = chat.id, role = MessageRole.USER,
            content = PromptExpansion.cleanTitle(text), attachments = if (fromComposer) _attachments.value else emptyList())
        val previous = messages.value.forConversation(chat.id).lastOrNull { it.role == MessageRole.USER }
        _dmHandoff.value = TeamDmHandoff(chat.agent, prompt, previous?.id, fromComposer)
        return prompt.id
    }

    /** The DM already has a known agent and id. No cold-start wait for the drawer list. */
    internal fun openTeamDm(requestId: String, nativeId: String) {
        viewModelScope.launch {
            val handoff = dmHandoff.value ?: return@launch
            if (!handoff.canOpen(currentConversation.value, requestId)) return@launch
            if (ai.antigem.ui.teams.TeamsNav.mainChatId.value != null) {
                _dmHandoff.value = null
                return@launch
            }
            _dmHandoff.value = handoff.copy(nativeId = nativeId)
            selectConversation(nativeId, handoff.agent)
        }
    }

    internal fun finishTeamDm(requestId: String) {
        viewModelScope.launch {
            val handoff = dmHandoff.value?.takeIf { it.prompt.id == requestId } ?: return@launch
            _dmHandoff.value = handoff.copy(finished = true)
        }
    }

    /** Return a rejected prompt to its composer once, keeping any new text and attachments. */
    internal fun consumeTeamDm(handoff: TeamDmHandoff): String? {
        if (!_dmHandoff.compareAndSet(handoff, null) || handoff.nativeId != null || !handoff.fromComposer) return null
        _attachments.update { (handoff.prompt.attachments + it).distinctBy { file -> file.id } }
        return handoff.prompt.content
    }

    private fun preparingTeamDm(): Boolean {
        val handoff = dmHandoff.value ?: return false
        val chat = store.currentConversation.value ?: return false
        return !handoff.finished && handoff.owns(chat) && chat.id != handoff.nativeId
    }

    private var outsideOpenJob: Job? = null

    /** Capture before switching agents. Absence on return alone can also mean deletion. */
    internal fun unsentVisit(chat: Conversation): Conversation? {
        if (!chat.isEmptyDraft(messages.value, dmHandoff.value) || chat.isRunning || chat.stepCount != 0) return null
        if (chat.id == newChatDraftId.value) return chat
        if (isLoadingConversation.value || isStreaming.value) return null
        return chat.takeUnless { allConversations.value.any { it.id == chat.id && it.agent == chat.agent } }
    }

    internal fun restoreVisitedChat(id: String, agent: AgentKind, draft: Conversation?, shared: Boolean) {
        outsideOpenJob?.cancel()
        val current = currentConversation.value
        if (current?.id == id && current.agent == agent) return
        if (agent !in enabledAgents.value) {
            ai.antigem.ui.components.AppToastHelper.showToast(
                L.chat.viewModel.agentlabelIsTurnedOffTurnIt(ai.antigem.data.homescreen.HomeIcons.agentLabel(agent)),
                ai.antigem.ui.components.ChatToastType.INFO
            )
            return
        }
        val chats = allConversations.value
        val listed = chats.any { it.id == id && it.agent == agent }
        if (!listed && draft?.id == id && draft.agent == agent) {
            attachNewChat(agent, shared, draft)
            return
        }
        if (!listed && chats.any { it.agent == agent }) {
            ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.previousChatUnavailable)
            return
        }
        openChatFromOutside(id, agent)
    }

    /**
     * A home-screen shortcut or widget asked for this chat. It opens once its agent's chats have loaded: right after a
     * cold start they are still on their way, and opening earlier would race Antigravity's start-up chat. The link's
     * agent is used, so a Claude chat never goes to Antigravity just because its list was not there yet.
     */
    fun openChatFromOutside(id: String, agent: AgentKind) {
        if (agent !in enabledAgents.value) {
            ai.antigem.ui.components.AppToastHelper.showToast(
                L.chat.viewModel.agentlabelIsTurnedOffTurnIt(ai.antigem.data.homescreen.HomeIcons.agentLabel(agent)),
                ai.antigem.ui.components.ChatToastType.INFO
            )
            return
        }
        outsideOpenJob?.cancel()
        outsideOpenJob = viewModelScope.launch {
            if (currentConversation.value?.id == id) return@launch
            val list = when (agent) {
                AgentKind.AGY -> _conversations
                AgentKind.CLAUDE -> claudeBackend.conversations
                AgentKind.OPENCODE -> openCodeBackend.conversations
                AgentKind.CODEX -> codexBackend.conversations
                AgentKind.LOCAL -> localBackend.conversations
                AgentKind.DSH -> dshBackend.conversations
                AgentKind.KIRO -> kiroBackend.conversations
            }
            withTimeoutOrNull(if (agent == AgentKind.AGY) 20_000L else 8_000L) { list.first { it.isNotEmpty() } }
            if (currentConversation.value?.id != id) selectConversation(id, agent)
        }
    }

    /** A home-screen "New chat": with [agent] (null or turned off: the new-chat default), after the start-up chat. */
    fun startNewChatFromOutside(agent: AgentKind?) {
        outsideOpenJob?.cancel()
        outsideOpenJob = viewModelScope.launch {
            // right after a cold start Antigravity opens its start-up chat first; a new chat made before could be replaced
            withTimeoutOrNull(4_000L) { currentConversation.first { it != null } }
            val usable = agent?.takeIf { it in enabledAgents.value }
            if (agent != null && usable == null) {
                ai.antigem.ui.components.AppToastHelper.showToast(
                    L.chat.viewModel.agentlabelIsTurnedOffStartingA(ai.antigem.data.homescreen.HomeIcons.agentLabel(agent)),
                    ai.antigem.ui.components.ChatToastType.INFO
                )
            }
            if (usable == null) startNewChat() else startNewChat(usable, useSharedDraft = true)
        }
    }

    /**
     * Voice call tile / shortcut: opens the AGY chat that last had a voice call (a new AGY chat when none did) and waits
     * until it is the chat on screen. Returns its id (null if it did not open in time).
     */
    suspend fun openLastCallChat(): String? {
        val target = findLastCallChat()
        withContext(Dispatchers.Main) {
            when {
                target == null -> startNewChat(AgentKind.AGY)
                currentConversation.value?.id != target.id -> selectConversation(target.id)
            }
        }
        return withTimeoutOrNull(15_000) {
            agyBackend.currentConversation.first { c -> c != null && c.agent == AgentKind.AGY && (target == null || c.id == target.id) }
        }?.id
    }

    /** A call started by the Voice call tile or shortcut: [openLastCallChat], then what the call button does for the chat on screen. */
    suspend fun prepareVoiceCallInLastCallChat(): Pair<String, Int> {
        openLastCallChat()
        agyBackend.currentConversation.value?.title?.takeIf { it.isNotBlank() && it != "New Chat" }
            ?.let { ai.antigem.data.voice.AgyVoiceCall.retitle(it) }
        return agyBackend.prepareVoiceCall()
    }

    /**
     * The newest AGY chat (not a cloud chat) that had a voice call: the ones the app remembers first; calls from before
     * it remembered them are found by asking the hub about the newest chats (it keeps each chat's calls).
     */
    private suspend fun findLastCallChat(): Conversation? {
        val hub = AuthPreferences.currentHubUrl.trimEnd('/')
        // right after the app starts, the chat list may still be on its way
        val all = agyBackend.conversations.value.ifEmpty {
            withTimeoutOrNull(8_000) { agyBackend.conversations.first { it.isNotEmpty() } } ?: emptyList()
        }
        val local = all.filter { it.agent == AgentKind.AGY && !it.isCloud }
        ai.antigem.data.voice.AgyVoicePreferences.callChats(hub)
            .firstNotNullOfOrNull { id -> local.firstOrNull { it.id == id } }
            ?.let { return it }
        val recent = local.sortedByDescending { it.updatedAt }.take(20)
        val lastCallAt = coroutineScope {
            recent.map { c ->
                async { c to ai.antigem.data.voice.AgyVoiceChats.fetch(c.id)?.maxOfOrNull { it.startedAtMs ?: 0L } }
            }.awaitAll()
        }
        val found = lastCallAt.mapNotNull { (c, at) -> at?.let { c to it } }.maxByOrNull { it.second }?.first ?: return null
        ai.antigem.data.voice.AgyVoicePreferences.rememberCallChat(hub, found.id)
        return found
    }

    fun startPersistentStream(conversationId: String) = agyBackend.startPersistentStream(conversationId)
    fun deleteConversation(id: String) {
        _contextSend.value?.takeIf { it.key.chat == id }?.let {
            discardContextSend = it
            contextSendJob?.cancel()
        }
        val returned = _returnedContextDrafts.value.filterKeys { it.chat == id }
        if (returned.isNotEmpty()) {
            _returnedContextDrafts.value = _returnedContextDrafts.value - returned.keys
            returned.values.forEach { it.attachments.forEach(::discardAttachment) }
        }
        savedFiles.remove(id)?.let { draft ->
            draft.deleted = true
            draft.items.value.forEach(::discardAttachment)
        }
        messageQueue.forget(queueKey(agentOf(id), id))
        when (agentOf(id)) {
            AgentKind.CLAUDE -> claudeBackend.deleteConversation(id)
            AgentKind.OPENCODE -> openCodeBackend.deleteConversation(id)
            AgentKind.CODEX -> codexBackend.deleteConversation(id)
            AgentKind.LOCAL -> localBackend.deleteConversation(id)
            AgentKind.DSH -> dshBackend.deleteConversation(id)
            AgentKind.KIRO -> kiroBackend.deleteConversation(id)
            AgentKind.AGY -> agyBackend.deleteConversation(id)
        }
        // files the app copied for this chat go with it (never the user's own files picked in Files)
        val copies = ai.antigem.data.files.AttachedFiles.takeCopiesOf(getApplication(), id)
        if (copies.isNotEmpty()) viewModelScope.launch(Dispatchers.IO) { ai.antigem.data.files.FileExplorerApi.delete(copies) }
        // Jarvis forgets it too: a deleted Jarvis chat is replaced by a new one on the next message
        ai.antigem.data.jarvis.JarvisController.onChatDeleted(id)
        // Agent memory: its history file goes too (memories it saved stay)
        ai.antigem.data.memory.MemorySync.onChatDeleted(id)
        // its home-screen shortcut is greyed out, and it leaves the app icon's menu
        ai.antigem.data.homescreen.HomeShortcuts.onChatDeleted(getApplication(), id)
        // its kept newest part (shown while a chat opened before loads) goes too, in memory and on disk
        ChatTails.forget(id)
    }
    fun forkConversation(id: String) {
        flushMemoryWait()
        if (agentOf(id) == AgentKind.KIRO) {
            // (Kiro can't copy a chat: the backend says so, nothing is left)
            kiroBackend.forkConversation(id)
        } else if (agentOf(id) == AgentKind.DSH) {
            // (dsh can't copy a chat: the backend says so, nothing is left)
            dshBackend.forkConversation(id)
        } else if (agentOf(id) == AgentKind.LOCAL) {
            agyBackend.detach()
            claudeBackend.detach()
            openCodeBackend.detach()
            codexBackend.detach()
            dshBackend.detach()
            kiroBackend.detach()
            localBackend.forkConversation(id)
        } else if (agentOf(id) == AgentKind.CODEX) {
            agyBackend.detach()
            claudeBackend.detach()
            openCodeBackend.detach()
            dshBackend.detach()
            kiroBackend.detach()
            codexBackend.forkConversation(id)
        } else if (agentOf(id) == AgentKind.OPENCODE) {
            agyBackend.detach()
            claudeBackend.detach()
            dshBackend.detach()
            kiroBackend.detach()
            openCodeBackend.forkConversation(id)
        } else if (agentOf(id) == AgentKind.CLAUDE) {
            agyBackend.detach()
            dshBackend.detach()
            kiroBackend.detach()
            claudeBackend.forkConversation(id)
        } else {
            dshBackend.detach()
            kiroBackend.detach()
            agyBackend.forkConversation(id)
        }
    }
    fun selectModel(modelId: String) = when {
        isClaudeActive -> claudeBackend.selectModel(modelId)
        isOpenCodeActive -> openCodeBackend.selectModel(modelId)
        isCodexActive -> codexBackend.selectModel(modelId)
        isLocalActive -> localBackend.selectModel(modelId)
        isDshActive -> dshBackend.selectModel(modelId)
        isKiroActive -> kiroBackend.selectModel(modelId)
        else -> agyBackend.selectModel(modelId)
    }
    /**
     * `/plu:` plugin skills and custom slash commands are expanded here, for every agent. Attached files go along as a
     * hidden list of their paths at the end (the agent opens them in place). Sends once copies still running are done.
     */
    fun sendMessage(content: String): Boolean {
        // The empty draft isn't a normal chat while its DM is being created. Leave a second
        // message in the composer instead of accidentally sending it without the member.
        if (preparingTeamDm()) return false
        if (content.isNotBlank() || _attachments.value.isNotEmpty()) {
            store.newChatDraftId.compareAndSet(currentConversation.value?.id, null)
        }
        val destination = currentConversation.value?.let { queueKey(it.agent, it.id) }
        val pending = _attachments.value.mapNotNull { uploadJobs[it.id] }
        if (pending.isEmpty() && !_isUploadingAttachment.value) {
            return sendNow(content)
        }
        viewModelScope.launch {
            for (job in pending) job.join()
            _isUploadingAttachment.first { !it }
            if (currentConversation.value?.let { queueKey(it.agent, it.id) } == destination) sendNow(content)
        }
        return true
    }

    private fun sendNow(content: String, delivery: QueueDelivery? = null): Boolean {
        if (preparingTeamDm()) {
            delivery?.rejected()
            return false
        }
        val attachments = delivery?.message?.attachments ?: _attachments.value
        // A failed bridge copy stays in the draft until retried or removed. Never
        // enqueue an empty path, even when a shortcut bypasses the composer.
        if (attachments.any { it.reference && it.path.isBlank() }) {
            delivery?.rejected()
            ai.antigem.ui.components.AppToastHelper.showToast(
                L.common.failed + " · " + L.common.retry, ai.antigem.ui.components.ChatToastType.ERROR
            )
            return false
        }
        val destination = currentConversation.value?.let { queueKey(it.agent, it.id) }
        // An explicit cancellation must always reach the running turn.
        if (delivery == null && isCodexActive && content.trim().equals("/stop", true) && attachments.isEmpty()) {
            stopStreaming()
            return true
        }
        if (delivery == null) when (messageQueue.enqueueIfNeeded(content, attachments)) {
            QueueDecision.FULL -> {
                ai.antigem.ui.components.AppToastHelper.showToast(L.queue.full, ai.antigem.ui.components.ChatToastType.ERROR)
                return false
            }
            QueueDecision.QUEUED -> {
                rememberCopies(destination?.chat, ai.antigem.data.files.AttachedFiles.refsOf(attachments))
                _attachments.value = emptyList()
                return true
            }
            QueueDecision.SEND -> Unit
        }
        val question = AntiGemGuide.question(content)
        if (_contextSend.value != null || (memoryWait != null && (question != null || PromptVariables.config.value.enabled) && delivery == null)) {
            if (delivery == null) {
                ai.antigem.ui.components.AppToastHelper.showToast(L.chat.screen.preparingContext, ai.antigem.ui.components.ChatToastType.INFO)
            } else delivery.defer()
            return false
        }
        // Local resolves explicit guide questions during inference without contacting the bridge.
        if (isLocalActive) {
            localBackend.sendMessage(content, delivery)
            return true
        }
        if (question != null && destination != null) {
            val cloud = currentConversation.value?.isCloud == true
            prepareContextSend(destination, content, attachments, delivery, prepare = {
                AntiGemGuide.prepare(getApplication(), question, cloud)
            }) { guide ->
                val typed = PromptExpansion.withGuide(content, "Active AntiGem agent: ${destination.agent.label()}.\n$guide")
                withSendAttachments(attachments, delivery) {
                    sendExpanded(content, typed, attachments, delivery, destination)
                }
            }
            return true
        }
        val jarvis = ai.antigem.data.jarvis.JarvisController
        val typed = PromptExpansion.expand(content, jarvis = jarvis.isAttached && jarvis.isJarvisTarget(currentConversation.value?.id))
        return sendExpanded(content, typed, attachments, delivery, destination)
    }

    /** Backends synchronously take the composer's files. Preserve files added for the next draft. */
    private inline fun withSendAttachments(attachments: List<ChatAttachment>, delivery: QueueDelivery?, send: () -> Unit) {
        if (delivery != null) return send()
        val next = _attachments.value
        _attachments.value = attachments
        try {
            send()
        } finally {
            _attachments.value = (_attachments.value + next).distinctBy { it.id }
        }
    }

    private fun sendExpanded(
        content: String, typed: String, attachments: List<ChatAttachment>, delivery: QueueDelivery?, destination: QueueKey?
    ): Boolean {
        val refs = ai.antigem.data.files.AttachedFiles.refsOf(attachments)
        // an Antigravity cloud chat runs in Google's cloud, where these paths mean nothing: its files go with the
        // message itself (AgyChatBackend.sendMessage), so its text gets no file list
        val listed = if (currentConversation.value?.isCloud == true) emptyList() else refs
        val jarvis = ai.antigem.data.jarvis.JarvisController
        val chatId = currentConversation.value?.id
        val expanded = if (listed.isEmpty()) typed
            else listOf(typed, ai.antigem.data.files.AttachedFiles.block(listed)).filter { it.isNotBlank() }.joinToString("\n\n")
        // a Jarvis chat on screen: its message carries Jarvis' hidden note (or goes to the voice Jarvis chat as a typed turn)
        val jarvisIntercepted = (if (jarvis.isAttached) jarvis.interceptScreenMessage(chatId, expanded) else expanded) ?: return true
        // a Teams member's chat: its turn notes go in front (no global context or Agent Memory: members have their own),
        // or the Team core sends it itself (a new DM's first message, a fresh start) and opens the chat
        val intercepted = (if (jarvisIntercepted === expanded) ai.antigem.data.teams.TeamCore.interceptScreenMessage(chatId, expanded) else jarvisIntercepted)
            ?: run { _attachments.value = emptyList(); return true }
        // a normal chat (a Jarvis chat carries its own guide instead): the app's global context goes in front
        val normal = intercepted === expanded
        // ...unless the message starts with the agent's own command: then it goes after the command, or waits
        val placement = if (normal) hiddenPlacement(typed) else HiddenPlacement.FRONT
        val send: (String?) -> Unit = { memory ->
            val context = if (normal && placement != HiddenPlacement.HOLD) {
                GlobalContext.outgoing(chatId, messages.value.any { it.role == MessageRole.USER })
            } else null
            fun dispatch(note: String?, deferred: Boolean = false) {
                val target = if (delivery != null) queueTarget() else null
                if (delivery != null && (target == null || destination != target.key || !target.accepts(delivery.steerTurn))) {
                    if (deferred || delivery.steerTurn != null) delivery.defer() else delivery.rejected()
                    return
                }
                val blocks = listOfNotNull(memory, note).map(PromptExpansion::hidden)
                val prompt = if (normal) expanded else intercepted
                val prepared = when {
                    blocks.isEmpty() -> prompt
                    placement == HiddenPlacement.AFTER -> (listOf(prompt) + blocks.reversed()).joinToString("\n\n")
                    else -> blocks.joinToString("") + prompt
                }
                if (delivery == null) rememberCopies(chatId, refs, attachments)
                context?.fingerprint?.let { stampGlobalContext(chatId, it) }
                if (memory != null) ai.antigem.data.memory.AgentMemory.markSent(chatId ?: currentConversation.value?.id)
                val backend = backendOf(currentConversation.value?.agent)
                if (deferred) {
                    withSendAttachments(attachments, delivery) { backend.sendMessage(prepared, delivery) }
                } else backend.sendMessage(prepared, delivery)
            }
            if (destination != null && context != null && context.needsResolution) {
                prepareContextSend(destination, content, attachments, delivery, prepare = {
                    val resolved = try {
                        context.resolve()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    val enabled = PromptVariables.config.value.enabled
                    if (enabled && resolved?.incomplete != false) {
                        AppToastHelper.showToast(L.chat.screen.contextVariablesIncomplete, ChatToastType.INFO)
                    }
                    context.note(resolved?.takeIf { enabled })
                }) { dispatch(it, true) }
            } else dispatch(context?.note())
        }
        if (delivery?.steerTurn != null) {
            send(null)
            return true
        }
        // Settings → Agents → Agent memory: a chat's first message also carries the memory text from the bridge (it
        // waits for it briefly); messages typed meanwhile go after it, in order
        memoryWait?.let { w -> w.queue += send; return true }
        val conv = currentConversation.value
        val hasEarlier = messages.value.any { m -> m.role == MessageRole.USER }
        // (not an Antigravity cloud chat: it runs in Google's cloud and cannot read the memory files)
        if (!normal || conv == null || conv.cloudProjectId != null || !ai.antigem.data.memory.AgentMemory.wants(conv.agent, chatId, hasEarlier)) {
            send(null)
            return true
        }
        // a command that goes alone: the memory text waits for the next message too
        if (placement == HiddenPlacement.HOLD) {
            resendMemoryLater(chatId)
            send(null)
            return true
        }
        val wait = MemoryWait().also { it.queue += send }
        memoryWait = wait
        messageQueue.refresh()
        wait.job = viewModelScope.launch {
            val memory = kotlinx.coroutines.withTimeoutOrNull(ai.antigem.data.memory.AgentMemory.waitMs() + 500) {
                ai.antigem.data.memory.AgentMemory.contextFor(conv.agent, conv.workspaceUri, content)
            }
            finishMemoryWait(wait, memory)
        }
        return true
    }

    /** A chat's first message waiting (briefly) for its Agent memory text, and the messages typed meanwhile. */
    private class MemoryWait {
        val queue = mutableListOf<(String?) -> Unit>()
        var job: kotlinx.coroutines.Job? = null
    }
    private var memoryWait: MemoryWait? = null

    /** Sends what waited: the first message with [memory] (null: without it), then the others in order. */
    private fun finishMemoryWait(wait: MemoryWait, memory: String?) {
        if (memoryWait !== wait) return
        memoryWait = null
        wait.queue.forEachIndexed { i, send -> send(if (i == 0) memory else null) }
        messageQueue.refresh()
    }

    /** Leaving the chat (another one, a new one, a fork): a message still waiting for its memory text goes now, without it. */
    private fun flushMemoryWait() {
        val wait = memoryWait ?: return
        wait.job?.cancel()
        finishMemoryWait(wait, null)
    }

    internal data class ContextSend(val key: QueueKey, val text: String)
    internal data class ContextDraft(val text: String, val attachments: List<ChatAttachment>)

    private val _contextSend = MutableStateFlow<ContextSend?>(null)
    internal val contextSend = _contextSend.asStateFlow()
    private val _returnedContextDrafts = MutableStateFlow<Map<QueueKey, ContextDraft>>(emptyMap())
    internal val returnedContextDrafts = _returnedContextDrafts.asStateFlow()
    private var contextSendJob: Job? = null
    private var discardContextSend: ContextSend? = null

    private fun selectedContextKey(): QueueKey? = store.currentConversation.value?.let { queueKey(it.agent, it.id) }

    internal fun ownsContextSend(send: ContextSend) = send.key == selectedContextKey()

    internal fun takeContextDraft(): String? {
        val key = selectedContextKey() ?: return null
        val returned = _returnedContextDrafts.value[key] ?: return null
        _returnedContextDrafts.value = _returnedContextDrafts.value - key
        _attachments.update { (returned.attachments + it).distinctBy { file -> file.id } }
        return returned.text
    }

    internal fun cancelContextSend() {
        if (_contextSend.value?.key == selectedContextKey()) contextSendJob?.cancel()
    }

    private fun prepareContextSend(
        key: QueueKey,
        content: String,
        attachments: List<ChatAttachment>,
        delivery: QueueDelivery?,
        prepare: suspend () -> String,
        dispatch: (String) -> Unit
    ) {
        val pending = ContextSend(key, content)
        if (delivery == null && attachments.isNotEmpty()) {
            val sentIds = attachments.map { it.id }.toHashSet()
            _attachments.update { files -> files.filterNot { it.id in sentIds } }
        }
        _contextSend.value = pending
        messageQueue.refresh()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var handedOff = false
            try {
                val note = prepare()
                currentCoroutineContext().ensureActive()
                if (!ownsContextSend(pending) || queueTarget()?.available == false) return@launch
                // A guide may hand off to a second preparation for global context variables.
                _contextSend.value = null
                contextSendJob = null
                dispatch(note)
                handedOff = true
            } finally {
                if (_contextSend.value === pending) {
                    _contextSend.value = null
                    contextSendJob = null
                }
                if (!handedOff) {
                    if (delivery != null) delivery.defer()
                    else if (discardContextSend === pending) attachments.forEach(::discardAttachment)
                    else _returnedContextDrafts.update { drafts ->
                        val older = drafts[key]
                        val text = listOfNotNull(older?.text, content).filter { it.isNotBlank() }.joinToString("\n")
                        drafts + (key to ContextDraft(text, older?.attachments.orEmpty() + attachments))
                    }
                }
                discardContextSend = null
                messageQueue.refresh()
            }
        }
        contextSendJob = job
        job.start()
    }

    /** The copies a sent message uses are kept under its chat (a new chat once it has its id), so deleting the chat deletes them. */
    private fun rememberCopies(
        chatId: String?,
        refs: List<ai.antigem.data.files.AttachedFiles.Ref>,
        attachments: List<ChatAttachment> = _attachments.value
    ) {
        // sent: these copies now belong to the chat, not to chips that could still be removed
        uploadFolders.keys.removeAll(attachments.map { it.id }.toSet())
        if (refs.none { ai.antigem.data.files.AttachedFiles.isUploadCopy(it.path) }) return
        val app = getApplication<Application>()
        if (!chatId.isNullOrBlank()) {
            ai.antigem.data.files.AttachedFiles.rememberCopies(app, chatId, refs)
            return
        }
        viewModelScope.launch {
            withTimeoutOrNull(120_000) { currentConversation.first { !it?.id.isNullOrBlank() } }
                ?.id?.let { ai.antigem.data.files.AttachedFiles.rememberCopies(app, it, refs) }
        }
    }
    /**
     * Where the app's hidden context (Global context, Agent memory) goes on a message. A message that starts with the
     * agent's own slash command must reach it with the command first: Antigravity runs a command only from the
     * message's first item, Claude Code only from text that starts with "/" (and reads all text after it as the
     * command's argument), and Codex and OpenCode run theirs without the text. So the context goes after the command
     * (an Antigravity command with text after it, which the agent then answers) or waits for the next message ([HOLD]:
     * not marked sent, so it goes along then).
     */
    private enum class HiddenPlacement { FRONT, AFTER, HOLD }
    private val LEADING_COMMAND = Regex("^/([A-Za-z0-9][A-Za-z0-9_.:-]*)(?=\\s|$)")

    private fun hiddenPlacement(typed: String): HiddenPlacement {
        val text = typed.trimStart()
        if (!text.startsWith("/")) return HiddenPlacement.FRONT
        val name = LEADING_COMMAND.find(text)?.groupValues?.get(1) ?: return HiddenPlacement.FRONT
        fun hold(list: List<ai.antigem.data.remote.SlashCommandItem>, commandsOnly: Boolean) =
            if (list.any { it.name.equals(name, ignoreCase = true) && (!commandsOnly || it.type == "command") }) HiddenPlacement.HOLD else HiddenPlacement.FRONT
        return when {
            isClaudeActive -> hold(claudeBackend.slashCommands.value, commandsOnly = false)
            // (their skills are attached by the app and the text goes along: the context can stay in front)
            isCodexActive -> hold(codexBackend.slashCommands.value, commandsOnly = true)
            isOpenCodeActive -> hold(openCodeBackend.slashCommands.value, commandsOnly = true)
            // dsh runs a command or a skill ("/name …") only as the message's whole text
            isDshActive -> hold(dshBackend.slashCommands.value, commandsOnly = false)
            // (Kiro runs its slash commands as the message; app commands like /model are handled before sending)
            isKiroActive -> hold(kiroBackend.slashCommands.value, commandsOnly = false)
            else -> {
                val (commands, rest) = ai.antigem.data.remote.SlashCommandsCache.leadingCommands(text) ?: return HiddenPlacement.FRONT
                when {
                    // the summary replaces the history, and the context is sent again after it anyway
                    commands.any { it.name.equals(ai.antigem.data.remote.SlashCommandsCache.COMPACT, ignoreCase = true) } -> HiddenPlacement.HOLD
                    // any text after a bare command would be a message for the agent to answer
                    rest.isBlank() -> HiddenPlacement.HOLD
                    else -> HiddenPlacement.AFTER
                }
            }
        }
    }

    /** A held-back message: the Agent memory text goes with the chat's next message (a new chat once it has its id). */
    private fun resendMemoryLater(chatId: String?) {
        if (!chatId.isNullOrBlank()) {
            ai.antigem.data.memory.AgentMemory.forget(chatId)
            return
        }
        viewModelScope.launch {
            withTimeoutOrNull(120_000) { currentConversation.first { !it?.id.isNullOrBlank() } }
                ?.id?.let { ai.antigem.data.memory.AgentMemory.forget(it) }
        }
    }

    /**
     * Settings → Agents → Global context, hidden in front of the message ([after]: behind it); a new chat is
     * remembered once it has its id.
     */
    private fun stampGlobalContext(chatId: String?, fingerprint: String) {
        if (!chatId.isNullOrBlank()) {
            GlobalContext.markSent(chatId, fingerprint)
        } else {
            viewModelScope.launch {
                kotlinx.coroutines.withTimeoutOrNull(120_000) { currentConversation.first { !it?.id.isNullOrBlank() } }
                    ?.id?.let { GlobalContext.markSent(it, fingerprint) }
            }
        }
    }

    /**
     * Undoing a chat's first prompt makes the chat start over: its next message is a first message again, with the
     * global context and the Agent memory text. Returns what to run once the undo worked (null: not the first prompt).
     */
    private fun restartIfFirst(targetId: String): (() -> Unit)? {
        val firstUser = messages.value.firstOrNull { it.role == MessageRole.USER } ?: return null
        if (firstUser.id != targetId) return null
        val chatId = currentConversation.value?.id?.takeIf { it.isNotBlank() } ?: return null
        return {
            ai.antigem.data.context.GlobalContext.restart(chatId)
            ai.antigem.data.memory.AgentMemory.forget(chatId)
        }
    }

    val isTranscribingAudio = agyBackend.isTranscribingAudio
    fun retryMessage(messageId: String) = when {
        isClaudeActive -> claudeBackend.regenerate(messageId)
        isOpenCodeActive -> openCodeBackend.regenerate(messageId)
        isCodexActive -> codexBackend.regenerate(messageId)
        isLocalActive -> localBackend.regenerate(messageId)
        isDshActive -> dshBackend.regenerate(messageId)
        isKiroActive -> kiroBackend.regenerate(messageId)
        else -> agyBackend.retryMessage(messageId)
    }
    fun prepareEditMessage(messageId: String): String? {
        if (isLocalActive) return null
        if (isDshActive) {
            dshNotSupported(L.chat.viewModel.editingASentMessage)
            return null
        }
        if (isKiroActive) {
            kiroNotSupported(L.chat.viewModel.editingASentMessage)
            return null
        }
        if (isCodexActive) {
            codexNotSupported(L.chat.viewModel.editingASentMessage)
            return null
        }
        if (isOpenCodeActive) {
            openCodeNotSupported(L.chat.viewModel.editingASentMessage)
            return null
        }
        if (isClaudeActive) {
            claudeNotSupported(L.chat.viewModel.editingASentMessage)
            return null
        }
        return agyBackend.prepareEditMessage(messageId)?.let { restoreAttachedFiles(it); editableText(it) }
    }
    fun revertAndEditLastUserMessage(targetMsg: ChatMessage, onRestored: (String) -> Unit) {
        val restart = restartIfFirst(targetMsg.id)
        var restoredText: String? = null
        val restored: (String) -> Unit = {
            restart?.invoke()
            restoreAttachedFiles(it)
            val text = editableText(it)
            ai.antigem.data.memory.MemorySync.onRewind(targetMsg.conversationId)
            restoredText = text
            onRestored(text)
        }
        if (isLocalActive) localBackend.editMessage(targetMsg.id, restored)
        else if (isDshActive) dshNotSupported(L.chat.viewModel.editingASentMessage)
        else if (isKiroActive) kiroNotSupported(L.chat.viewModel.editingASentMessage)
        else if (isCodexActive) codexBackend.editMessage(targetMsg.id, restored)
        else if (isOpenCodeActive) openCodeBackend.editMessage(targetMsg.id, restoreFiles = false, restored)
        else if (isClaudeActive) claudeBackend.editMessage(targetMsg.id, restoreCode = false, restored)
        else {
            val before = currentConversation.value?.id
            agyBackend.revertAndEditLastUserMessage(targetMsg, restored)
            // Taking back the first prompt makes Antigravity start a new chat (the old one has nothing left). The input
            // box keeps one draft per chat and loads the new chat's (empty) one when the chat changes, so the text put
            // back above vanished: it becomes the new chat's draft, and the box shows it there.
            val after = currentConversation.value?.id
            val text = restoredText
            if (after != null && after != before && !text.isNullOrEmpty()) {
                setDraft(after, androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length)))
            }
        }
    }

    /** Claude: edit a sent prompt in a copy of the chat that ends before it; optionally restore the files changed since. */
    fun editClaudeMessage(targetMsg: ChatMessage, restoreCode: Boolean, onRestored: (String) -> Unit) {
        val restart = restartIfFirst(targetMsg.id)
        val restored: (String) -> Unit = {
            ai.antigem.data.memory.MemorySync.onRewind(targetMsg.conversationId)
            restart?.invoke()
            restoreAttachedFiles(it)
            onRestored(editableText(it))
        }
        if (isLocalActive) localBackend.editMessage(targetMsg.id, restored)
        else if (isDshActive) dshNotSupported(L.chat.viewModel.editingASentMessage)
        else if (isKiroActive) kiroNotSupported(L.chat.viewModel.editingASentMessage)
        else if (isCodexActive) codexBackend.editMessage(targetMsg.id, restored)
        else if (isOpenCodeActive) openCodeBackend.editMessage(targetMsg.id, restoreCode, restored)
        else claudeBackend.editMessage(targetMsg.id, restoreCode, restored)
    }

    internal suspend fun memoryPages(c: Conversation, tailOnly: Boolean, consume: (List<ChatMessage>) -> Boolean) {
        when (c.agent) {
            AgentKind.CLAUDE -> claudeBackend.memoryPages(c.id, tailOnly, consume)
            AgentKind.OPENCODE -> openCodeBackend.memoryPages(c.id, tailOnly, consume)
            AgentKind.CODEX -> codexBackend.memoryPages(c.id, tailOnly, consume)
            AgentKind.DSH -> dshBackend.memoryPages(c.id, tailOnly, consume)
            AgentKind.KIRO -> kiroBackend.memoryPages(c.id, tailOnly, consume)
            AgentKind.AGY, AgentKind.LOCAL -> Unit
        }
    }

    /** Sidebar export / share of a Claude chat that is not open. */
    suspend fun loadClaudeMessages(conversationId: String): List<ChatMessage> = claudeBackend.loadMessages(conversationId)

    /** Sidebar export / share of an OpenCode chat that is not open. */
    suspend fun loadOpenCodeMessages(conversationId: String): List<ChatMessage> = openCodeBackend.loadMessages(conversationId)

    /** Sidebar export / share of a Codex chat that is not open. */
    suspend fun loadCodexMessages(conversationId: String): List<ChatMessage> = codexBackend.loadMessages(conversationId)

    /** Sidebar export / share of a DeepSeek Harness chat that is not open. */
    suspend fun loadDshMessages(conversationId: String): List<ChatMessage> = dshBackend.loadMessages(conversationId)

    /** Sidebar export / share of a Kiro chat that is not open. */
    suspend fun loadKiroMessages(conversationId: String): List<ChatMessage> = kiroBackend.loadMessages(conversationId)

    /** Sidebar export / share of a Local chat that is not open. */
    suspend fun loadLocalMessages(conversationId: String): List<ChatMessage> = localBackend.loadMessages(conversationId)

    fun renameConversation(id: String, title: String) {
        when (agentOf(id)) {
            AgentKind.CLAUDE -> claudeBackend.renameConversation(id, title)
            AgentKind.OPENCODE -> openCodeBackend.renameConversation(id, title)
            AgentKind.CODEX -> codexBackend.renameConversation(id, title)
            AgentKind.LOCAL -> localBackend.renameConversation(id, title)
            AgentKind.DSH -> dshBackend.renameConversation(id, title)
            AgentKind.KIRO -> kiroBackend.renameConversation(id, title)
            AgentKind.AGY -> agyBackend.renameConversation(id, title)
        }
    }

    /** Archives / unarchives a chat, each agent the way it stores it (AGY annotations, OpenCode session, Claude bridge list). */
    fun setConversationArchived(id: String, archived: Boolean) {
        when (agentOf(id)) {
            AgentKind.CLAUDE -> claudeBackend.setArchived(id, archived)
            AgentKind.OPENCODE -> openCodeBackend.setArchived(id, archived)
            AgentKind.CODEX -> codexBackend.setArchived(id, archived)
            AgentKind.LOCAL -> localBackend.setArchived(id, archived)
            AgentKind.DSH -> dshBackend.setArchived(id, archived)
            AgentKind.KIRO -> kiroBackend.setArchived(id, archived)
            AgentKind.AGY -> agyBackend.setArchived(id, archived)
        }
    }

    /** Sidebar archive view (archived chats only). Kept in memory only: the app always starts on the normal list. */
    private val _showArchivedChats = MutableStateFlow(false)
    val showArchivedChats: StateFlow<Boolean> = _showArchivedChats.asStateFlow()
    fun setShowArchivedChats(on: Boolean) { _showArchivedChats.value = on }
    fun stopStreaming() {
        cancelContextSend()
        store.stop(messageQueue, backendOf(store.currentConversation.value?.agent))
    }

    /** Messages sent while the agent was working, waiting to be delivered (queued-messages card). */
    val queuedMessages = byAgent(agyBackend.queuedMessages, claudeBackend.queuedMessages, noQueued, codexBackend.queuedMessages, noQueued, dshBackend.queuedMessages, kiroBackend.queuedMessages)
    fun sendQueuedNow(id: String) { if (isKiroActive) kiroBackend.sendQueuedNow(id) else if (isDshActive) dshBackend.sendQueuedNow(id) else if (isCodexActive) codexBackend.sendQueuedNow(id) else if (isClaudeActive) claudeBackend.sendQueuedNow(id) else if (!isOpenCodeActive && !isLocalActive) agyBackend.sendQueuedNow(id) }
    fun deleteQueued(id: String) { if (isKiroActive) kiroBackend.deleteQueued(id) else if (isDshActive) dshBackend.deleteQueued(id) else if (isCodexActive) codexBackend.deleteQueued(id) else if (!isClaudeActive && !isOpenCodeActive && !isLocalActive) agyBackend.deleteQueued(id) }
    fun applyQuotaSummary(summary: ai.antigem.domain.model.QuotaSummaryResponse) = agyBackend.applyQuotaSummary(summary)
    fun refreshQuotas(force: Boolean = true, showToastFeedback: Boolean = false) {
        if (isLocalActive) {
            localBackend.refreshModels()
        } else if (isKiroActive) {
            kiroBackend.refreshModels()
        } else if (isDshActive) {
            dshBackend.refreshModels()
        } else if (isCodexActive) {
            codexBackend.refreshModels()
            viewModelScope.launch { codexBackend.refreshRateLimits() }
        } else if (isOpenCodeActive) {
            openCodeBackend.refreshModels()
        } else if (isClaudeActive) {
            claudeBackend.refreshInfo(force)
            agyBackend.refreshQuotas(force, showToastFeedback = false)
        } else {
            agyBackend.refreshQuotas(force, showToastFeedback)
        }
    }
    fun approveAndExecuteTerminalTool(toolCall: ai.antigem.domain.model.ToolCall, messageId: String, scope: String? = null) = if (isKiroActive) kiroBackend.approveTool(toolCall) else if (isDshActive) dshBackend.approveTool(toolCall) else if (isCodexActive) codexBackend.approveTool(toolCall) else if (isOpenCodeActive) openCodeBackend.approveTool(toolCall) else if (isClaudeActive) claudeBackend.approveTool(toolCall) else agyBackend.approveAndExecuteTerminalTool(toolCall, messageId, scope)
    fun rejectTerminalTool(toolCall: ai.antigem.domain.model.ToolCall, messageId: String, reason: String? = null) = if (isKiroActive) kiroBackend.rejectTool(toolCall, reason) else if (isDshActive) dshBackend.rejectTool(toolCall, reason) else if (isCodexActive) codexBackend.rejectTool(toolCall, reason) else if (isOpenCodeActive) openCodeBackend.rejectTool(toolCall, reason) else if (isClaudeActive) claudeBackend.rejectTool(toolCall, reason) else agyBackend.rejectTerminalTool(toolCall, messageId, reason)
    fun approveAllPendingTools(list: List<PendingToolApproval>) = if (isKiroActive) list.forEach { kiroBackend.approveTool(it.toolCall) } else if (isDshActive) list.forEach { dshBackend.approveTool(it.toolCall) } else if (isCodexActive) list.forEach { codexBackend.approveTool(it.toolCall) } else if (isOpenCodeActive) list.forEach { openCodeBackend.approveTool(it.toolCall) } else if (isClaudeActive) list.forEach { claudeBackend.approveTool(it.toolCall) } else agyBackend.approveAllPendingTools(list)
    fun rejectAllPendingTools(list: List<PendingToolApproval>, reason: String? = null) = if (isKiroActive) list.forEach { kiroBackend.rejectTool(it.toolCall, reason) } else if (isDshActive) list.forEach { dshBackend.rejectTool(it.toolCall, reason) } else if (isCodexActive) list.forEach { codexBackend.rejectTool(it.toolCall, reason) } else if (isOpenCodeActive) list.forEach { openCodeBackend.rejectTool(it.toolCall, reason) } else if (isClaudeActive) list.forEach { claudeBackend.rejectTool(it.toolCall, reason) } else agyBackend.rejectAllPendingTools(list, reason)
    fun terminateRunningTerminalTool(toolCall: ai.antigem.domain.model.ToolCall, messageId: String) = if (isKiroActive) kiroBackend.stopStreaming() else if (isDshActive) dshBackend.stopStreaming() else if (isCodexActive) codexBackend.stopStreaming() else if (isOpenCodeActive) openCodeBackend.stopStreaming() else if (isClaudeActive) claudeBackend.stopStreaming() else agyBackend.terminateRunningTerminalTool(toolCall, messageId)
    fun proceedAfterTermination(toolCall: ai.antigem.domain.model.ToolCall, messageId: String, userInstructions: String?) {
        if (isClaudeActive || isOpenCodeActive || isCodexActive || isLocalActive || isDshActive || isKiroActive) {
            store.terminatedToolDialog.value = null
            return
        }
        agyBackend.proceedAfterTermination(toolCall, messageId, userInstructions)
    }
    fun submitUserChoices(toolCall: ai.antigem.domain.model.ToolCall, messageId: String, responses: List<ai.antigem.data.remote.dto.AskQuestionResponseItemDto>, summaryDisplay: String) = if (isKiroActive) kiroBackend.submitChoices(toolCall, responses) else if (isDshActive) dshBackend.submitChoices(toolCall, responses) else if (isCodexActive) codexBackend.submitChoices(toolCall, responses) else if (isOpenCodeActive) openCodeBackend.submitChoices(toolCall, responses) else if (isClaudeActive) claudeBackend.submitChoices(toolCall, responses, summaryDisplay) else agyBackend.submitUserChoices(toolCall, messageId, responses, summaryDisplay)
    fun skipUserChoices(toolCall: ai.antigem.domain.model.ToolCall, messageId: String, responses: List<ai.antigem.data.remote.dto.AskQuestionResponseItemDto> = emptyList()) = if (isKiroActive) kiroBackend.cancelChoices(toolCall) else if (isDshActive) dshBackend.cancelChoices(toolCall) else if (isCodexActive) codexBackend.cancelChoices(toolCall) else if (isOpenCodeActive) openCodeBackend.cancelChoices(toolCall) else if (isClaudeActive) claudeBackend.skipChoices(toolCall) else agyBackend.skipUserChoices(toolCall, messageId, responses)
    fun cancelUserChoices(toolCall: ai.antigem.domain.model.ToolCall, messageId: String) = if (isKiroActive) kiroBackend.cancelChoices(toolCall) else if (isDshActive) dshBackend.cancelChoices(toolCall) else if (isCodexActive) codexBackend.cancelChoices(toolCall) else if (isOpenCodeActive) openCodeBackend.cancelChoices(toolCall) else if (isClaudeActive) claudeBackend.cancelChoices(toolCall) else agyBackend.cancelUserChoices(toolCall, messageId)

    val mcpServers = mcpManager.mcpServers
    val isMcpLoading = mcpManager.isMcpLoading
    val isMcpRefreshing = mcpManager.isMcpRefreshing
    val refreshingMcpServer = mcpManager.refreshingMcpServer
    val mcpErrorMessage = mcpManager.mcpErrorMessage
    val mcpStatusMessage = mcpManager.mcpStatusMessage
    fun clearMcpStatus() = mcpManager.clearMcpStatus()
    val availableCascadePlugins = mcpManager.availableCascadePlugins
    val isCascadePluginsLoading = mcpManager.isCascadePluginsLoading
    val installingCascadePluginId = mcpManager.installingCascadePluginId
    fun loadMcpServers() = mcpManager.loadMcpServers()
    fun refreshMcpServers(targetServer: String? = null) = mcpManager.refreshMcpServers(targetServer)
    fun toggleMcpServer(serverName: String, enabled: Boolean) = mcpManager.toggleMcpServer(serverName, enabled)
    fun saveMcpServer(spec: ai.antigem.domain.model.McpServerSpec, rawJsonString: String? = null) = mcpManager.saveMcpServer(spec, rawJsonString)
    fun deleteMcpServer(serverName: String) = mcpManager.deleteMcpServer(serverName)
    fun loadAvailableCascadePlugins(query: String = "") = mcpManager.loadAvailableCascadePlugins(query)
    fun installCascadeMcpPlugin(plugin: ai.antigem.data.remote.dto.AvailableCascadePluginDto) = mcpManager.installCascadeMcpPlugin(plugin)

    val allSkills = pluginsManager.allSkills
    val isSkillsLoading = pluginsManager.isSkillsLoading
    val skillsFilterScope = pluginsManager.skillsFilterScope
    val installedPlugins = pluginsManager.installedPlugins
    val isInstalledPluginsLoading = pluginsManager.isInstalledPluginsLoading
    val googlePluginsCatalog = pluginsManager.googlePluginsCatalog
    val isGooglePluginsLoading = pluginsManager.isGooglePluginsLoading
    val installingGooglePluginId = pluginsManager.installingGooglePluginId
    val deletingPluginId = pluginsManager.deletingPluginId
    val pluginActionStatusMessage = pluginsManager.pluginActionStatusMessage
    val pluginActionErrorMessage = pluginsManager.pluginActionErrorMessage
    fun clearPluginActionStatus() = pluginsManager.clearPluginActionStatus()
    fun setSkillsFilterScope(scope: String) = pluginsManager.setSkillsFilterScope(scope)
    fun loadAllSkills(scope: String = skillsFilterScope.value) = pluginsManager.loadAllSkills(scope)
    fun loadAllInstalledPlugins() = pluginsManager.loadAllInstalledPlugins()
    fun loadGooglePluginsCatalog() = pluginsManager.loadGooglePluginsCatalog()
    fun installGooglePlugin(pluginId: String, pluginName: String = pluginId) = pluginsManager.installGooglePlugin(pluginId, pluginName)
    fun deleteInstalledPlugin(pluginId: String, pluginName: String = pluginId) = pluginsManager.deleteInstalledPlugin(pluginId, pluginName)

    val globalSecuritySettings = securityManager.globalSecuritySettings
    val globalSettingsError = securityManager.globalSettingsError
    val isGlobalSettingsLoading = securityManager.isGlobalSettingsLoading
    val projectsList = securityManager.projectsList
    val isProjectsLoading = securityManager.isProjectsLoading
    fun loadSecurityAndProjectSettings() = securityManager.loadSecurityAndProjectSettings()
    fun addGlobalPermissionGrant(action: String, pattern: String, decision: String) = securityManager.addGlobalPermissionGrant(action, pattern, decision)
    fun removeGlobalPermissionGrant(rawRule: String) = securityManager.removeGlobalPermissionGrant(rawRule)
    fun changeGlobalPermissionGrantDecision(rawRule: String, newDecision: String) = securityManager.changeGlobalPermissionGrantDecision(rawRule, newDecision)
    fun updateGlobalArtifactReviewMode(mode: String) = securityManager.updateGlobalArtifactReviewMode(mode)
    fun updateGlobalSecurityPreset(autoExec: String, fileAccess: String) = securityManager.updateGlobalSecurityPreset(autoExec, fileAccess)
    fun updateGlobalCustomTerminalPolicy(policy: String) = securityManager.updateGlobalCustomTerminalPolicy(policy)
    fun updateGlobalCustomFileAccessPolicy(policy: String) = securityManager.updateGlobalCustomFileAccessPolicy(policy)
    fun updateGlobalTerminalSandbox(enabled: Boolean) = securityManager.updateGlobalTerminalSandbox(enabled)
    fun setProjectInheritGlobal(project: ai.antigem.data.remote.AgyHubClient.ProjectItem) = securityManager.setProjectInheritGlobal(project)
    fun updateProjectPreset(project: ai.antigem.data.remote.AgyHubClient.ProjectItem, autoExec: String, fileAccess: String, artifactReview: String? = null) = securityManager.updateProjectPreset(project, autoExec, fileAccess, artifactReview)
    fun setCommandAutoExecutionPolicy(policy: String) = securityManager.setCommandAutoExecutionPolicy(policy)
    fun setCommandSandboxEnabled(enabled: Boolean) = securityManager.setCommandSandboxEnabled(enabled)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _conversations = store.conversations
    // Share the ViewModel lifetime, but also keep StateFlow's list equality
    // checks off Main when a provider republishes a large history.
    private val historyScope = viewModelScope + Dispatchers.Default
    /** Every conversation of the enabled agents, Jarvis' own chats included. */
    val allConversations: StateFlow<List<Conversation>> = combine(_conversations, claudeBackend.conversations, openCodeBackend.conversations, combine(codexBackend.conversations, localBackend.conversations, dshBackend.conversations, kiroBackend.conversations) { x, l, d, k -> listOf(x, l, d, k) }, enabledAgents) { agy, claude, openCode, others, enabled ->
        val codex = others[0]
        val local = others[1]
        val dsh = others[2]
        val kiro = others[3]
        // a disabled agent's chats stay on disk but are not listed
        mergeAgentConversations(buildList {
            if (AgentKind.AGY in enabled) add(agy)
            if (AgentKind.CLAUDE in enabled) add(claude)
            if (AgentKind.OPENCODE in enabled) add(openCode)
            if (AgentKind.CODEX in enabled) add(codex)
            if (AgentKind.LOCAL in enabled) add(local)
            if (AgentKind.DSH in enabled) add(dsh)
            if (AgentKind.KIRO in enabled) add(kiro)
        })
    }.stateIn(historyScope, SharingStarted.Eagerly, emptyList())

    init {
        // The project chooser follows all enabled agents. Cloud workspaces belong to the cloud section.
        historyScope.launch {
            allConversations.map { chats ->
                chats.asSequence().filterNot { it.isCloud }.map { it.workspaceUri }
                    .filter { it.isNotBlank() }.distinct().toList()
            }.distinctUntilChanged().collect { IdeDaemonManager.updateChatProjects(it) }
        }
    }

    /**
     * Sidebar list: every agent's conversations together, newest first. Jarvis' chats are listed under Jarvis; they also
     * show here when the user chose so (Settings → Jarvis: none, their own Jarvis text chats, or all Jarvis chats).
     */
    val conversations: StateFlow<List<Conversation>> = combine(
        // Teams' own chats (a member's seat in a group, side chats, tasks) are not listed; DMs the user opened are
        combine(allConversations, ai.antigem.data.agent.HiddenChats.hiddenFromList) { all, hidden ->
            if (hidden.isEmpty()) all else all.filter { it.id !in hidden }
        },
        ai.antigem.data.jarvis.JarvisPreferences.chatIds, ai.antigem.data.jarvis.JarvisPreferences.enabled.state,
        ai.antigem.data.jarvis.JarvisPreferences.jarvisInAll.state, ai.antigem.data.jarvis.JarvisManagers.managers
    ) { all, jarvisIds, jarvisOn, inAll, managers ->
        when {
            !jarvisOn || jarvisIds.isEmpty() || inAll == "all" -> all
            inAll == "text" -> all.filter { it.id !in jarvisIds || it.id in managers.keys }
            else -> all.filter { it.id !in jarvisIds }
        }
    }.stateIn(historyScope, SharingStarted.Eagerly, emptyList())

    /** The Jarvis filter in the sidebar: the chats Jarvis opened. */
    val jarvisConversations: StateFlow<List<Conversation>> = combine(
        allConversations, ai.antigem.data.jarvis.JarvisPreferences.chatIds, ai.antigem.data.jarvis.JarvisPreferences.enabled.state
    ) { all, jarvisIds, jarvisOn ->
        if (!jarvisOn) emptyList() else all.filter { it.id in jarvisIds }
    }.stateIn(historyScope, SharingStarted.Eagerly, emptyList())

    private val _currentConversation = store.currentConversation
    val currentConversation: StateFlow<Conversation?> = _currentConversation.asStateFlow()
    val newChatDraftId = store.newChatDraftId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val runningCommands: StateFlow<List<RunningCommand>> = currentConversation
        .map { it?.let { chat -> chat.agent to chat.id } }.distinctUntilChanged()
        .flatMapLatest { owner ->
            if (owner == null) flowOf(emptyList<RunningCommand>())
            else backendOf(owner.first).runningCommands.map { commands ->
                commands.filter { it.agent == owner.first && it.conversationId == owner.second }
            }
        }.afterCommandDelay().stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptyList())

    suspend fun killRunningCommand(command: RunningCommand): Boolean =
        backendOf(command.agent).killRunningCommand(command)

    private val _sharedConversationPreview = MutableStateFlow<ai.antigem.ui.components.SharedConversationData?>(null)
    val sharedConversationPreview: StateFlow<ai.antigem.ui.components.SharedConversationData?> = _sharedConversationPreview.asStateFlow()

    private val _isSharedConversationLoading = MutableStateFlow(false)
    val isSharedConversationLoading: StateFlow<Boolean> = _isSharedConversationLoading.asStateFlow()

    private val _incomingMarkdownPreview = MutableStateFlow<Pair<String, String>?>(null)
    val incomingMarkdownPreview: StateFlow<Pair<String, String>?> = _incomingMarkdownPreview.asStateFlow()

    internal val requestedMainChat = MutableStateFlow<ai.antigem.ui.navigation.ChatTarget?>(null)
    val requestedViewMode = MutableStateFlow<String?>(null)

    fun requestViewMode(mode: String) {
        requestedViewMode.value = mode
    }

    fun consumeRequestedViewMode() {
        requestedViewMode.value = null
    }

    /** Main-window links may arrive before the first composition. */
    private val pendingSettings = MutableStateFlow<SettingsLaunch?>(null)
    internal val requestedSettingsSection = pendingSettings.asStateFlow()

    fun requestSettingsSection(section: String) {
        pendingSettings.value = SettingsLaunch.named(section)
    }

    internal fun consumeRequestedSettingsSection(request: SettingsLaunch): Boolean =
        pendingSettings.compareAndSet(request, null)

    /** Antigravity's chat state (shared store); Claude Code keeps its own, see [messages]. */
    private val _messages = store.messages
    private val agentMessages = byAgent(_messages, claudeBackend.messages, openCodeBackend.messages, codexBackend.messages, localBackend.messages, dshBackend.messages, kiroBackend.messages)

    internal fun messagesForChat(chat: Conversation?, messages: List<ChatMessage>): List<ChatMessage> {
        val otherId = chat?.takeIf { it.agent == AgentKind.CODEX }?.let { codexBackend.otherIdForDraft(it.id) }
        return messages.forConversation(chat?.id, otherId)
    }

    /**
     * Messages of the chat on screen, from the agent that owns it; while the agent loads a chat opened before, its kept
     * newest part (see [ChatTails]).
     */
    val screenFeed: StateFlow<ScreenFeed> =
        combine(store.currentConversation, agentMessages, agentLoading, ChatTails.version) { conv, msgs, loading, _ ->
            val out = ChatTails.pick(conv?.id, conv?.agent, messagesForChat(conv, msgs), loading)
            val shownLoading = loading || ChatTails.awaitingAgent(conv?.id)
            ScreenFeed(conv?.id, out, shownLoading)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ScreenFeed(store.currentConversation.value?.id, agentMessages.value, agentLoading.value))

    /** Messages of the chat on screen (see [screenFeed]). */
    val messages: StateFlow<List<ChatMessage>> =
        screenFeed.map { it.messages }.stateIn(viewModelScope, SharingStarted.Eagerly, screenFeed.value.messages)

    /** The chat on screen is loading (see [screenFeed]). */
    val isLoadingConversation: StateFlow<Boolean> =
        screenFeed.map { it.loading }.stateIn(viewModelScope, SharingStarted.Eagerly, screenFeed.value.loading)

    // ==================== PROJECT CHECKPOINTS ====================

    /**
     * The open chat [id] has older messages its agent did not load (a long chat opens on its newest part), or shows
     * only its kept newest part while its agent loads it: readers of the whole chat then read it themselves.
     */
    fun hasOlderMessages(id: String): Boolean = id.isNotBlank() && (ChatTails.isShowing(id) || backendOf(openAgentOf(id)).hasOlderHistory(id))

    /**
     * The chat screen's question: the open chat's agent holds older messages it can load now (its loader row on top).
     * Not while the chat shows its kept tail: nothing can be loaded before the agent has the chat (a cut tail has the
     * loader row from its row window anyway), and a short chat must not show one for that moment.
     */
    fun hasOlderToLoad(id: String): Boolean = id.isNotBlank() && !ChatTails.isShowing(id) && backendOf(openAgentOf(id)).hasOlderHistory(id)

    /** Asks the open chat's agent for its older messages (see [hasOlderMessages]; not while it is still loading the chat). */
    fun loadOlderMessages(id: String) {
        val open = store.currentConversation.value ?: return
        if (id.isNotBlank() && open.id == id && !ChatTails.isShowing(id)) backendOf(open.agent).loadOlder()
    }

    /** The open chat [id] goes back to its newest part when its agent holds much more (see AgentChatBackend.trimToNewest). */
    fun trimOpenChat(id: String) {
        if (id.isNotBlank() && store.currentConversation.value?.id == id) backendOf(openAgentOf(id)).trimToNewest()
    }

    /** The agent of chat [id], looked up in the open chat first (read by the chat screen on every update). */
    private fun openAgentOf(id: String): AgentKind = store.currentConversation.value?.takeIf { it.id == id }?.agent ?: agentOf(id)

    private fun backendOf(agent: AgentKind?): ai.antigem.data.agent.AgentChatBackend = when (agent) {
        AgentKind.CLAUDE -> claudeBackend
        AgentKind.OPENCODE -> openCodeBackend
        AgentKind.CODEX -> codexBackend
        AgentKind.LOCAL -> localBackend
        AgentKind.DSH -> dshBackend
        AgentKind.KIRO -> kiroBackend
        else -> agyBackend
    }

    /** Project checkpoints of the open chat's messages, by message id (empty while checkpoints are off). */
    val messageCheckpoints: StateFlow<Map<String, ai.antigem.data.checkpoint.CheckpointSummary>> =
        combine(store.currentConversation, messages, ai.antigem.data.checkpoint.ProjectCheckpoints.byKey) { conv, msgs, byKey ->
            if (conv == null || byKey.isEmpty()) emptyMap()
            else {
                val backend = backendOf(conv.agent)
                buildMap {
                    for (m in msgs) {
                        if (m.role != MessageRole.USER) continue
                        val cp = backend.checkpointKey(m)?.let { byKey[it] } ?: continue
                        put(m.id, cp)
                    }
                }
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Other chats (any agent) still running in the project at [path]. */
    fun runningChatsInProject(path: String): Int {
        val open = store.currentConversation.value?.id
        return allConversations.value.count {
            it.id != open && (it.isRunning || it.notFullyIdle) && ai.antigem.data.checkpoint.ProjectCheckpoints.pathOf(it.workspaceUri) == path
        }
    }

    init {
        // the open chat's checkpoints are looked up whenever its messages (or the checkpoints) change
        viewModelScope.launch(Dispatchers.Default) {
            ai.antigem.data.checkpoint.ProjectCheckpoints.refreshSettings()
            combine(
                store.currentConversation, messages,
                ai.antigem.data.checkpoint.ProjectCheckpoints.settings,
                ai.antigem.data.checkpoint.ProjectCheckpoints.changes
            ) { conv, msgs, settings, changes ->
                if (conv == null || conv.isCloud || settings?.isOn != true) null
                else {
                    val backend = backendOf(conv.agent)
                    Triple(conv.workspaceUri, msgs.mapNotNullTo(LinkedHashSet()) { m -> m.takeIf { it.role == MessageRole.USER }?.let { backend.checkpointKey(it) } }, changes)
                }
            }.distinctUntilChanged().collectLatest { req ->
                if (req == null) return@collectLatest
                delay(300)
                ai.antigem.data.checkpoint.ProjectCheckpoints.warm(req.first)
                if (req.second.isNotEmpty()) ai.antigem.data.checkpoint.ProjectCheckpoints.lookup(req.first, req.second)
            }
        }
    }

    private val _thinkingPreference = MutableStateFlow(ai.antigem.domain.model.ThinkingPreference())
    val thinkingPreference: StateFlow<ai.antigem.domain.model.ThinkingPreference> = _thinkingPreference.asStateFlow()

    private val _userEmail = store.userEmail
    val userEmail: StateFlow<String?> = _userEmail.asStateFlow()

    private val _projectId = MutableStateFlow("rising-fact-p41fc")
    val projectId: StateFlow<String> = _projectId.asStateFlow()

    private val _tier = MutableStateFlow("pro")
    val tier: StateFlow<String> = _tier.asStateFlow()

    private val _contextWindowLimit = MutableStateFlow(10)
    val contextWindowLimit: StateFlow<Int> = _contextWindowLimit.asStateFlow()

    private val _summaryModelIdPref = MutableStateFlow("always_ask")
    val summaryModelIdPref: StateFlow<String> = _summaryModelIdPref.asStateFlow()

    private val _isSummarizing = MutableStateFlow(false)
    val isSummarizing: StateFlow<Boolean> = _isSummarizing.asStateFlow()

    private val _summarizingModelName = MutableStateFlow("")
    val summarizingModelName: StateFlow<String> = _summarizingModelName.asStateFlow()

    private val _summaryError = MutableStateFlow<String?>(null)
    val summaryError: StateFlow<String?> = _summaryError.asStateFlow()

    private val _pendingQueuedUserMessage = MutableStateFlow<String?>(null)
    val pendingQueuedUserMessage: StateFlow<String?> = _pendingQueuedUserMessage.asStateFlow()

    private val _postponedThreshold = MutableStateFlow<Int?>(null)
    val postponedThreshold: StateFlow<Int?> = _postponedThreshold.asStateFlow()

    private val _attachments = store.attachments
    val attachments: StateFlow<List<ai.antigem.domain.model.ChatAttachment>> = _attachments.asStateFlow()

    private val _isUploadingAttachment = MutableStateFlow(false)
    /** True while picked images are being prepared (shrunk); sending waits for it. */
    val isUploadingAttachment: StateFlow<Boolean> = _isUploadingAttachment.asStateFlow()

    // Backends keep using store.attachments for the visible composer. Each
    // picker and copy captures its draft before suspending, so a late result
    // still updates that draft after New chat or a trip through history.
    private inner class DraftFiles {
        private val saved = MutableStateFlow<List<ChatAttachment>>(emptyList())
        val items get() = if (this === activeFiles) _attachments else saved
        var pending = 0
        var cloud = false
        var deleted = false

        fun preparing(delta: Int) {
            pending += delta
            if (this === activeFiles) _isUploadingAttachment.value = pending > 0
        }
    }

    private var activeFiles = DraftFiles()
    private var activeFilesKey: String? = null
    private val savedFiles = mutableMapOf<String, DraftFiles>()

    internal fun switchDraftFiles(from: String, to: String, carry: Boolean) {
        if (activeFilesKey == to) return
        if (!carry) {
            val previous = activeFiles
            val files = _attachments.value
            val next = savedFiles.remove(to) ?: DraftFiles()
            val restored = next.items.value
            next.items.value = emptyList()
            activeFiles = next
            if (files.isNotEmpty() || previous.pending > 0) {
                previous.items.value = files
                savedFiles[from] = previous
            }
            _attachments.value = restored
            _isUploadingAttachment.value = activeFiles.pending > 0
        }
        activeFilesKey = to
    }

    /** Files being copied to the bridge machine: attachment id → 0..1, shown on their chips. Sending waits for them. */
    private val _attachmentProgress = store.attachmentProgress
    val attachmentProgress: StateFlow<Map<String, Float>> = _attachmentProgress.asStateFlow()
    private val uploadJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    /** The copy folder made for each attachment picked here (deleted if the chip is removed before sending). */
    private val uploadFolders = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Android's picker. An image becomes a shrunk copy the model sees directly; any other file is streamed (never read
     * into memory) to the bridge machine and the agent gets its path there.
     */
    fun addAttachmentsFromUris(uris: List<android.net.Uri>, context: android.content.Context) {
        if (uris.isEmpty()) return
        val appContext = context.applicationContext
        val draft = activeFiles
        draft.cloud = currentConversation.value?.isCloud == true
        viewModelScope.launch {
            draft.preparing(1)
            try {
                for (uri in uris) {
                    draft.addFromUri(uri, appContext)
                }
            } finally {
                draft.preparing(-1)
            }
        }
    }

    fun addAttachmentFromUri(uri: android.net.Uri, context: android.content.Context) {
        addAttachmentsFromUris(listOf(uri), context)
    }

    private fun newAttachmentId() = "att_${System.currentTimeMillis()}_${(0..999).random()}"

    /**
     * True (with a toast) for a file an Antigravity cloud chat can't take: the hub sends it files up to
     * [ai.antigem.data.agent.agy.AgyCloud.MAX_FILE_BYTES]. Always false in other chats, and when the size is unknown.
     */
    private fun DraftFiles.tooLargeForCloud(fileName: String, size: Long): Boolean {
        if (size <= ai.antigem.data.agent.agy.AgyCloud.MAX_FILE_BYTES || !cloud) return false
        ai.antigem.ui.components.AppToastHelper.showToast(
            L.chat.viewModel.filenameIsTooLargeCloudAgents(fileName), ai.antigem.ui.components.ChatToastType.ERROR
        )
        return true
    }

    private suspend fun DraftFiles.addFromUri(uri: android.net.Uri, context: android.content.Context) {
        var fileName = "attachment_${System.currentTimeMillis()}"
        try {
            val contentResolver = context.contentResolver
            var fileSize = 0L
            withContext(Dispatchers.IO) {
                contentResolver.query(uri, null, null, null, null)?.use {
                    if (it.moveToFirst()) {
                        val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (nameIndex >= 0) fileName = it.getString(nameIndex) ?: fileName
                        if (sizeIndex >= 0 && !it.isNull(sizeIndex)) fileSize = it.getLong(sizeIndex)
                    }
                }
            }

            val ext = fileName.substringAfterLast('.', "").lowercase()
            val mimeType = contentResolver.getType(uri)
                ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"

            if (mimeType.startsWith("image/")) {
                val shrunk = withContext(Dispatchers.IO) { ai.antigem.data.files.ImageShrinker.fromUri(context, uri, mimeType, fileSize) }
                if (deleted) return
                if (shrunk != null) {
                    items.value = items.value + ChatAttachment(
                        id = newAttachmentId(),
                        name = ai.antigem.data.files.ImageShrinker.nameFor(fileName, shrunk),
                        path = "",
                        isImage = true,
                        localUri = uri.toString(),
                        size = shrunk.bytes.size.toLong(),
                        mimeType = shrunk.mimeType,
                        base64 = android.util.Base64.encodeToString(shrunk.bytes, android.util.Base64.NO_WRAP)
                    )
                    return
                }
                // an image Android cannot decode (e.g. TIFF) goes to the agent as a file
            }
            if (deleted || tooLargeForCloud(fileName, fileSize)) return
            startCopy(uri, context, fileName, fileSize, mimeType)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.e("ChatViewModel", "Failed to add attachment from uri $uri: ${t.message}")
            ai.antigem.ui.components.AppToastHelper.showToast(
                L.chat.viewModel.couldNotAttachFilenameValue(fileName, t.message ?: t.javaClass.simpleName),
                ai.antigem.ui.components.ChatToastType.ERROR
            )
        }
    }

    fun retryAttachment(id: String, context: android.content.Context) {
        val file = _attachments.value.firstOrNull { it.id == id && it.reference && it.path.isBlank() } ?: return
        val uri = file.localUri ?: return
        if (uploadJobs.containsKey(id) || _attachmentProgress.value.containsKey(id)) return
        activeFiles.startCopy(android.net.Uri.parse(uri), context.applicationContext, file.name, file.size,
            file.mimeType ?: "application/octet-stream", id)
    }

    /** Retry with the same chip ID and draft position, but a fresh remote folder. */
    private fun DraftFiles.startCopy(
        uri: android.net.Uri, context: android.content.Context, fileName: String, fileSize: Long,
        mimeType: String, retryId: String? = null
    ) {
        val id = retryId ?: newAttachmentId()
        val folder = "${ai.antigem.data.files.AttachedFiles.UPLOADS_DIR}/${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val safeName = fileName.replace('/', '_').replace('\u0000', '_').trim().ifBlank { "attachment" }.take(200)
        if (retryId == null) items.value = items.value + ChatAttachment(
            id = id,
            name = fileName,
            path = "",
            localUri = uri.toString(),
            size = fileSize,
            mimeType = mimeType,
            reference = true
        )
        uploadFolders[id] = folder
        _attachmentProgress.update { it + (id to 0f) }
        val job = viewModelScope.launch {
            var sentTotal = 0L
            var lastPercent = -1
            val result = ai.antigem.data.files.FileExplorerApi.upload(
                input = { context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("the file cannot be read") },
                length = -1,
                targetPath = "$folder/$safeName"
            ) { sent ->
                sentTotal = sent
                if (fileSize > 0) {
                    val percent = (sent * 100 / fileSize).toInt().coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        _attachmentProgress.update { m -> if (id in m) m + (id to percent / 100f) else m }
                    }
                }
            }
            val path = result.path
            if (result.ok && !path.isNullOrBlank()) {
                val size = if (fileSize > 0) fileSize else sentTotal
                items.update { list -> list.map { if (it.id == id) it.copy(path = path, size = size) else it } }
            } else if (isActive) {
                uploadFolders.remove(id)?.let { failedFolder ->
                    viewModelScope.launch(Dispatchers.IO) {
                        ai.antigem.data.files.FileExplorerApi.delete(listOf(failedFolder))
                    }
                }
                ai.antigem.ui.components.AppToastHelper.showToast(
                    L.chat.viewModel.couldNotCopyFilenameToThe(fileName, result.error ?: L.chat.viewModel.unknownError),
                    ai.antigem.ui.components.ChatToastType.ERROR
                )
            }
        }
        uploadJobs[id] = job
        job.invokeOnCompletion {
            uploadJobs.remove(id)
            _attachmentProgress.update { it - id }
        }
    }

    /**
     * Files picked in the app's Files screen: they are already on the agent's machine, so nothing is copied and the
     * agent opens the originals. An image also goes to the model as a shrunk copy, so the model sees it right away.
     */
    fun addExplorerFiles(entries: List<ai.antigem.data.files.ExplorerEntry>) {
        val files = entries.filter { !it.isDir }
        if (files.isEmpty()) return
        val draft = activeFiles
        draft.cloud = currentConversation.value?.isCloud == true
        viewModelScope.launch {
            draft.preparing(1)
            try {
                for (e in files) {
                    if (draft.items.value.any { it.reference && it.path == e.path }) continue
                    val mime = ai.antigem.data.files.AttachedFiles.mimeOf(e.name)
                    var att = ChatAttachment(
                        id = newAttachmentId(),
                        name = e.name,
                        path = e.path,
                        size = e.size,
                        mimeType = mime,
                        url = ai.antigem.data.files.FileExplorerApi.rawUrl(e.path),
                        reference = true
                    )
                    if (mime.startsWith("image/")) {
                        val shrunk = try {
                            shrinkBridgeImage(e, mime)
                        } catch (t: Throwable) {
                            if (t is kotlinx.coroutines.CancellationException) throw t
                            Log.w("ChatViewModel", "Could not prepare ${e.path} as an image: ${t.message}")
                            null
                        }
                        if (shrunk != null) {
                            att = att.copy(isImage = true, mimeType = shrunk.mimeType, base64 = android.util.Base64.encodeToString(shrunk.bytes, android.util.Base64.NO_WRAP))
                        }
                    }
                    // (an image goes to a cloud chat as its shrunk copy, any size)
                    if (att.base64.isNullOrBlank() && draft.tooLargeForCloud(e.name, e.size)) continue
                    if (!draft.deleted) draft.items.value = draft.items.value + att
                }
            } finally {
                draft.preparing(-1)
            }
        }
    }

    /** The shrunk copy of an image on the bridge machine: read in place when this phone can, else downloaded (streamed) first. */
    private suspend fun shrinkBridgeImage(e: ai.antigem.data.files.ExplorerEntry, mime: String): ai.antigem.data.files.ImageShrinker.Shrunk? =
        withContext(Dispatchers.IO) {
            val api = ai.antigem.data.files.FileExplorerApi
            if (api.isLocallyReadable(e.path)) return@withContext ai.antigem.data.files.ImageShrinker.fromFile(java.io.File(e.path), mime)
            if (e.size > MAX_IMAGE_DOWNLOAD_BYTES) return@withContext null
            val dir = java.io.File(getApplication<Application>().cacheDir, "attach-images").apply { mkdirs() }
            val tmp = java.io.File(dir, UUID.randomUUID().toString())
            try {
                if (!api.download(e.path, tmp).ok) null else ai.antigem.data.files.ImageShrinker.fromFile(tmp, mime)
            } finally {
                tmp.delete()
            }
        }

    /** Editing a sent message puts its files back as chips. */
    private fun restoreAttachedFiles(raw: String) {
        val refs = ai.antigem.data.files.AttachedFiles.parse(raw)
        if (refs.isEmpty()) return
        addExplorerFiles(refs.map { ai.antigem.data.files.ExplorerEntry(name = it.path.trimEnd('/').substringAfterLast('/'), path = it.path, isDir = false, size = it.size) })
    }

    /** The text of a sent message as the user typed it (no hidden instructions, no file list). */
    private fun editableText(raw: String): String =
        PromptExpansion.collapse(ai.antigem.data.files.AttachedFiles.extract(raw, "edit").first)

    fun addProjectFileAttachment(filePath: String, fileName: String) {
        viewModelScope.launch {
            val file = java.io.File(filePath)
            val ext = fileName.substringAfterLast('.', "").lowercase()
            val mimeType = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            val isImg = mimeType.startsWith("image/")
            val isAud = mimeType.startsWith("audio/")
            val b64 = if (file.exists()) {
                android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP)
            } else ""

            val att = ai.antigem.domain.model.ChatAttachment(
                id = "att_${System.currentTimeMillis()}_${(0..999).random()}",
                name = fileName,
                path = filePath,
                isImage = isImg,
                isAudio = isAud,
                size = file.length(),
                mimeType = mimeType,
                base64 = b64.ifBlank { null }
            )
            _attachments.value = _attachments.value + att
        }
    }

    fun removeAttachment(attachmentId: String) {
        val target = _attachments.value.find { it.id == attachmentId }
        _attachments.value = _attachments.value.filter { it.id != attachmentId }
        if (target != null) discardAttachment(target)
    }

    fun clearAttachments() {
        val atts = _attachments.value
        _attachments.value = emptyList()
        atts.forEach { discardAttachment(it) }
    }

    /**
     * An attachment removed before it was sent: its copy stops and what the app made for it is deleted. A file the user
     * picked in Files is their own and is never touched.
     */
    private fun discardAttachment(target: ChatAttachment) {
        val job = uploadJobs.remove(target.id)
        job?.cancel()
        if (target.reference) {
            val folder = uploadFolders.remove(target.id) ?: return
            val delete: () -> Unit = { viewModelScope.launch(Dispatchers.IO) { ai.antigem.data.files.FileExplorerApi.delete(listOf(folder)) } }
            // a running copy is removed once it has stopped (the bridge drops the partial file itself)
            if (job != null) job.invokeOnCompletion { delete() } else delete()
            return
        }
        if (target.path.isNotBlank() && !target.path.startsWith("content://") && !target.path.startsWith("/data/")) {
            viewModelScope.launch(Dispatchers.IO) {
                agyHubClient.deleteMediaArtifact(target.path)
            }
        }
    }

    private val _isDevModeEnabled = MutableStateFlow(false)
    val isDevModeEnabled: StateFlow<Boolean> = _isDevModeEnabled.asStateFlow()

    private val _terminatedToolDialog = store.terminatedToolDialog
    val terminatedToolDialog: StateFlow<Pair<ai.antigem.domain.model.ToolCall, String>?> = _terminatedToolDialog.asStateFlow()

    fun dismissTerminatedToolDialog() {
        _terminatedToolDialog.value = null
    }

    fun setDevModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.setDevModeEnabled(enabled)
        }
    }

    fun updateCustomSystemPrompt(prompt: String?) {
        val conv = _currentConversation.value ?: return
        val updated = conv.copy(customSystemPrompt = if (prompt.isNullOrBlank()) null else prompt.trim())
        _currentConversation.value = updated
        _conversations.value = _conversations.value.map { if (it.id == updated.id) updated else it }
    }

    val chatFontScale = authPrefs.chatFontScale
    val themeMode: StateFlow<String> = authPrefs.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, authPreferences.getThemeModeSync())
    val agyHubUrl = authPrefs.agyHubUrl
    val agyBridgeHttpUrl = authPrefs.agyBridgeHttpUrl
    val useSshTerminal = authPrefs.useSshTerminal
    val isLocalToolsEnabled = authPrefs.isLocalToolsEnabled
    val isLocalToolsInstalled = authPrefs.isLocalToolsInstalled

    val commandAutoExecutionPolicy = authPrefs.commandAutoExecutionPolicy
    val commandSandboxEnabled = authPrefs.commandSandboxEnabled
    val requireApprovalForFileEdits = authPrefs.requireApprovalForFileEdits
    val defaultApprovalScope = authPrefs.defaultApprovalScope
    val groupChatsByWorkspace: StateFlow<Boolean> = authPrefs.groupChatsByWorkspace
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isFloatingBubbleEnabled: StateFlow<Boolean> = authPrefs.isFloatingBubbleEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingBubbleEnabledSync())

    val autoShowFloatingBubbleOnMinimize: StateFlow<Boolean> = authPrefs.autoShowFloatingBubbleOnMinimize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getAutoShowFloatingBubbleOnMinimizeSync())

    val isFloatingSwitcherEnabled: StateFlow<Boolean> = authPrefs.isFloatingSwitcherEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherEnabledSync())

    val floatingSwitcherOrientation: StateFlow<String> = authPrefs.floatingSwitcherOrientation
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherOrientationSync())

    val floatingSwitcherHandleIcon: StateFlow<String> = authPrefs.floatingSwitcherHandleIcon
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherHandleIconSync())

    val floatingSwitcherItems: StateFlow<List<String>> = authPrefs.floatingSwitcherItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherItemsSync())

    val chatHeaderItems: StateFlow<List<String>> = authPrefs.chatHeaderItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getChatHeaderItemsSync())

    val floatingSwitcherAutoCollapseSec: StateFlow<Int> = authPrefs.floatingSwitcherAutoCollapseSec
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherAutoCollapseSecSync())

    val floatingSwitcherPosX: StateFlow<Float> = authPrefs.floatingSwitcherPosX
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherPositionSync().first)

    val floatingSwitcherPosY: StateFlow<Float> = authPrefs.floatingSwitcherPosY
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingSwitcherPositionSync().second)

    fun setFloatingSwitcherEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveFloatingSwitcherEnabled(enabled)
        }
    }

    fun setFloatingSwitcherOrientation(orientation: String) {
        viewModelScope.launch {
            authPrefs.saveFloatingSwitcherOrientation(orientation)
        }
    }

    fun setFloatingSwitcherHandleIcon(icon: String) {
        viewModelScope.launch {
            authPrefs.saveFloatingSwitcherHandleIcon(icon)
        }
    }

    fun setFloatingSwitcherItems(items: List<String>) {
        viewModelScope.launch {
            authPrefs.saveFloatingSwitcherItems(items)
        }
    }

    fun setChatHeaderItems(items: List<String>) {
        viewModelScope.launch {
            authPrefs.saveChatHeaderItems(items)
        }
    }

    fun setFloatingSwitcherAutoCollapseSec(sec: Int) {
        viewModelScope.launch {
            authPrefs.saveFloatingSwitcherAutoCollapseSec(sec)
        }
    }

    private var saveFloatingSwitcherJob: kotlinx.coroutines.Job? = null

    fun saveFloatingSwitcherPosition(x: Float, y: Float) {
        saveFloatingSwitcherJob?.cancel()
        saveFloatingSwitcherJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(250)
            authPrefs.saveFloatingSwitcherPosition(x, y)
        }
    }

    fun resetFloatingSwitcherPosition() {
        saveFloatingSwitcherJob?.cancel()
        viewModelScope.launch {
            authPrefs.saveFloatingSwitcherPosition(0.95f, 0.50f)
        }
    }

    fun setGroupChatsByWorkspace(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveGroupChatsByWorkspace(enabled)
        }
    }

    /** Fold runs of agent steps into pills: see [ai.antigem.ui.chat.StepGroups]. */
    val groupAgentSteps: StateFlow<Boolean> = authPrefs.groupAgentSteps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getGroupAgentStepsSync())

    fun setGroupAgentSteps(enabled: Boolean) {
        viewModelScope.launch { authPrefs.saveGroupAgentSteps(enabled) }
    }

    /** How many steps in a row fold into a pill (Group Agent Steps → Fold after). */
    val groupStepsMin: StateFlow<Int> = authPrefs.groupStepsMin
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getGroupStepsMinSync())

    fun setGroupStepsMin(steps: Int) {
        viewModelScope.launch { authPrefs.saveGroupStepsMin(steps) }
    }

    val showMessageStats: StateFlow<Boolean> = authPrefs.showMessageStats
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getShowMessageStatsSync())

    fun setShowMessageStats(show: Boolean) {
        viewModelScope.launch { authPrefs.saveShowMessageStats(show) }
    }

    fun setFloatingBubbleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveFloatingBubbleEnabled(enabled)
        }
    }

    fun setAutoShowFloatingBubbleOnMinimize(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveAutoShowFloatingBubbleOnMinimize(enabled)
        }
    }

    val isFloatingDiagnosticsEnabled: StateFlow<Boolean> = authPrefs.isFloatingDiagnosticsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingDiagnosticsEnabledSync())

    fun setFloatingDiagnosticsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveFloatingDiagnosticsEnabled(enabled)
        }
    }

    val isNetworkInspectorEnabled: StateFlow<Boolean> = authPrefs.isNetworkInspectorEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getNetworkInspectorEnabledSync())

    fun setNetworkInspectorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveNetworkInspectorEnabled(enabled)
        }
    }

    val isFloatingNetworkInspectorEnabled: StateFlow<Boolean> = authPrefs.isFloatingNetworkInspectorEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), authPrefs.getFloatingNetworkInspectorEnabledSync())

    fun setFloatingNetworkInspectorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.saveFloatingNetworkInspectorEnabled(enabled)
        }
    }


    fun setRequireApprovalForFileEdits(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.setRequireApprovalForFileEdits(enabled)
        }
    }

    fun setDefaultApprovalScope(scope: String) {
        viewModelScope.launch {
            authPrefs.setDefaultApprovalScope(scope)
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch {
            authPrefs.saveThemeMode(mode)
        }
    }

    /** Remote hub sign-in: hands the pasted localhost redirect address to the server (see AgyBridgeService.forwardLoginCallback). */
    fun forwardLoginCallback(browserUrl: String, callbackUrl: String, onResult: (Result<String>) -> Unit) {
        if (pendingLoginUrl.value != browserUrl) return
        viewModelScope.launch {
            val result = ai.antigem.data.remote.AgyBridgeService.instance.forwardLoginCallback(callbackUrl)
            if (pendingLoginUrl.value != browserUrl) return@launch
            if (result.isSuccess) agyBackend.onLoginCallbackForwarded()
            onResult(result)
        }
    }

    fun saveServerUrls(hubUrl: String, bridgeUrl: String) {
        viewModelScope.launch { persistServerUrls(hubUrl, bridgeUrl) }
    }

    internal suspend fun persistServerUrls(hubUrl: String, bridgeUrl: String) {
        if (hubUrl.isNotBlank()) {
            authPrefs.saveAgyHubUrl(hubUrl.trim())
            agyHubClient.clearCsrfToken()
        }
        if (bridgeUrl.isNotBlank()) authPrefs.saveAgyBridgeHttpUrl(bridgeUrl.trim())
    }

    fun setUseSshTerminal(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.setUseSshTerminal(enabled)
            if (enabled) {
                authPrefs.setTerminalToolEnabled(true)
            }
        }
    }

    fun setLocalToolsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authPrefs.setLocalToolsEnabled(enabled)
            if (enabled) {
                authPrefs.setTerminalToolEnabled(true)
            }
        }
    }

    fun setChatFontScale(scale: Float) {
        viewModelScope.launch {
            authPrefs.saveChatFontScale(scale)
        }
    }

    /** Settings → Appearance → App text size; the caller restarts the activity right after (AppFontScale.restart). */
    fun setAppFontScale(scale: Float) {
        val v = scale.coerceIn(ai.antigem.theme.AppFontScale.MIN, ai.antigem.theme.AppFontScale.MAX)
        authPrefs.saveAppFontScaleSync(v)
        viewModelScope.launch {
            authPrefs.saveAppFontScale(v)
        }
    }

    fun setContextWindowLimit(limit: Int) {
        viewModelScope.launch {
            authPrefs.setContextWindowLimit(limit)
        }
    }

    fun setSummaryModelId(modelId: String) {
        viewModelScope.launch {
            authPrefs.setSummaryModelId(modelId)
        }
    }

    fun postponeSummarization(extraCount: Int) {
        val currentCount = _messages.value.size
        _postponedThreshold.value = currentCount + extraCount
    }

    fun updateSummaryMessage(messageId: String, newSummary: String) {
        val conv = _currentConversation.value ?: return
        val updated = _messages.value.map {
            if (it.id == messageId) it.copy(content = newSummary) else it
        }
        _messages.value = updated
        val lastSummary = updated.filter { it.role == MessageRole.SUMMARY }.lastOrNull()?.content
        val updatedConv = conv.copy(summary = lastSummary)
        _currentConversation.value = updatedConv
        _conversations.value = _conversations.value.map { if (it.id == updatedConv.id) updatedConv else it }
    }

    fun deleteSummaryMessage(messageId: String) {
        val conv = _currentConversation.value ?: return
        val updated = _messages.value.filterNot { it.id == messageId }
        _messages.value = updated
        val lastSummary = updated.filter { it.role == MessageRole.SUMMARY }.lastOrNull()?.content
        val updatedConv = conv.copy(summary = lastSummary)
        _currentConversation.value = updatedConv
        _postponedThreshold.value = null
        _conversations.value = _conversations.value.map { if (it.id == updatedConv.id) updatedConv else it }
    }

    fun updateSummary(newSummary: String) {
        val latestSummaryMsg = _messages.value.filter { it.role == MessageRole.SUMMARY }.lastOrNull()
        if (latestSummaryMsg != null) {
            updateSummaryMessage(latestSummaryMsg.id, newSummary)
        } else {
            val conv = _currentConversation.value ?: return
            val updated = conv.copy(summary = if (newSummary.isBlank()) null else newSummary)
            _currentConversation.value = updated
            _conversations.value = _conversations.value.map { if (it.id == updated.id) updated else it }
        }
    }

    fun deleteSummary() {
        val latestSummaryMsg = _messages.value.filter { it.role == MessageRole.SUMMARY }.lastOrNull()
        if (latestSummaryMsg != null) {
            deleteSummaryMessage(latestSummaryMsg.id)
        } else {
            val conv = _currentConversation.value ?: return
            val updated = conv.copy(summary = null)
            _currentConversation.value = updated
            _postponedThreshold.value = null
            _conversations.value = _conversations.value.map { if (it.id == updated.id) updated else it }
        }
    }

    fun setThinkingPreference(pref: ai.antigem.domain.model.ThinkingPreference) {
        _thinkingPreference.value = pref
    }


    private val _isNetworkConnectedState = MutableStateFlow(isNetworkConnected())
    val isNetworkConnectedState: StateFlow<Boolean> = _isNetworkConnectedState.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isNetworkConnectedState.value = true
        }
        override fun onLost(network: Network) {
            _isNetworkConnectedState.value = isNetworkConnected()
        }
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            _isNetworkConnectedState.value = hasInternet
        }
    }

    fun isNetworkConnected(): Boolean {
        return try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            android.util.Log.e("ChatViewModel", "Error checking network connectivity: ${e.message}", e)
            false
        }
    }

    private val _conversationError = store.conversationError
    val conversationError: StateFlow<String?> = byAgent(_conversationError, claudeBackend.conversationError, openCodeBackend.conversationError, codexBackend.conversationError, localBackend.conversationError, dshBackend.conversationError, kiroBackend.conversationError)


    private val _conversationDrafts = mutableMapOf<String, androidx.compose.ui.text.input.TextFieldValue>()

    private fun queueKey(agent: AgentKind, id: String) = QueueKey(agent, id, when {
        agent == AgentKind.LOCAL || !AuthPreferences.currentRemoteMode -> "local"
        agent == AgentKind.AGY -> AuthPreferences.currentHubUrl
        else -> AuthPreferences.currentBridgeHttpUrl
    })

    /** A fresh snapshot from the selected backend. Combined UI flows may still describe the previous chat. */
    private fun queueTarget(): QueueTarget? {
        val c = store.currentConversation.value ?: return null
        if (c.readOnly || c.agent !in enabledAgents.value || ai.antigem.data.agent.HiddenChats.isQuiet(c.id) ||
            ai.antigem.data.jarvis.JarvisController.isJarvisTarget(c.id) ||
            ai.antigem.data.teams.TeamCore.memberOfListedChat(c.id) != null) return null
        val backend = backendOf(c.agent)
        val turn = backend.queueTurn.value?.takeIf { it.chat == c.id }
        val available = when (c.agent) {
            AgentKind.AGY -> systemConnectionState.value.canSend && !agyBackend.isReconnecting.value && !agyBackend.readFailed.value
            AgentKind.CLAUDE -> claudeAccount.state.value.withCustomModels(
                ai.antigem.data.agent.claude.ClaudeChatBackend.providerOf(claudeBackend.selectedModelId.value).isNotBlank()
            ) == ai.antigem.data.agent.claude.ClaudeStatus.READY
            AgentKind.CODEX -> codexBackend.state.value.withCustomModels(
                ai.antigem.data.agent.codex.codexProviderOf(codexBackend.selectedModelId.value).isNotBlank()
            ) == ai.antigem.data.agent.codex.CodexState.READY
            AgentKind.OPENCODE -> openCodeBackend.state.value == ai.antigem.data.agent.opencode.OpenCodeState.READY
            AgentKind.DSH -> dshBackend.state.value == ai.antigem.data.agent.dsh.DshState.READY
            AgentKind.KIRO -> kiroBackend.state.value == ai.antigem.data.agent.kiro.KiroState.READY
            AgentKind.LOCAL -> localBackend.state.value == ai.antigem.data.agent.local.LocalState.READY &&
                (!localBackend.engineBusy.value || turn != null)
        }
        val waiting = when (c.agent) {
            AgentKind.AGY -> agyBackend.hasPendingSend(c.id) || agyBackend.isCurrentChatActivelyRunning.value || agyBackend.isCurrentChatBackgroundActive.value ||
                trajectoryEngine.isWaitingInteraction || pendingApprovals.value.isNotEmpty() || agyBackend.queuedMessages.value.isNotEmpty()
            AgentKind.CLAUDE -> claudeBackend.isCurrentChatActivelyRunning.value || claudeBackend.pendingPermissions.value.isNotEmpty() ||
                claudeBackend.queuedMessages.value.isNotEmpty() || claudeBackend.isCompacting.value
            AgentKind.CODEX -> codexBackend.pendingApprovals.value.isNotEmpty() || codexBackend.queuedMessages.value.isNotEmpty()
            AgentKind.OPENCODE -> openCodeBackend.pendingPermissions.value.isNotEmpty()
            AgentKind.DSH -> dshBackend.pendingApprovals.value.isNotEmpty() || dshBackend.queuedMessages.value.isNotEmpty()
            AgentKind.KIRO -> kiroBackend.pendingApprovals.value.isNotEmpty() || kiroBackend.queuedMessages.value.isNotEmpty()
            AgentKind.LOCAL -> false
        }
        val preparing = _contextSend.value?.key == queueKey(c.agent, c.id)
        val busy = waiting || backend.isStreaming.value || memoryWait != null || preparing || turn != null
        val ready = available && !backend.isLoadingConversation.value
        val canInterrupt = ready && turn != null && memoryWait == null && !preparing && when (c.agent) {
            AgentKind.AGY -> !agyBackend.hasPendingSend(c.id) && !trajectoryEngine.isWaitingInteraction &&
                pendingApprovals.value.isEmpty() && agyBackend.queuedMessages.value.isEmpty()
            AgentKind.CLAUDE -> !claudeBackend.isCompacting.value && claudeBackend.pendingPermissions.value.isEmpty() &&
                claudeBackend.queuedMessages.value.isEmpty()
            else -> !waiting
        }
        val last = backend.messages.value.lastOrNull()
        val finished = !busy && last?.conversationId == c.id && last.role == MessageRole.ASSISTANT && !last.isStreaming
        return QueueTarget(
            queueKey(c.agent, c.id), busy, ready,
            failed = backend.conversationError.value != null || (finished && last.content.contains("<!-- error")),
            completedHistory = finished, canSendNow = canInterrupt, turn = turn,
            canSteer = c.agent == AgentKind.CODEX && canInterrupt
        )
    }

    val messageQueue = MessageQueueManager(
        viewModelScope, AndroidQueueStorage(application), ::queueTarget,
        deliver = { key, delivery ->
            if (key == queueTarget()?.key) sendNow(delivery.message.text, delivery)
            else if (delivery.steerTurn != null) delivery.defer() else delivery.rejected()
        },
        interrupt = { key, turn, message ->
            backendOf(key.agent).interruptForQueue(turn, message)
        },
        storageError = {
            ai.antigem.ui.components.AppToastHelper.showToast(L.queue.storageError, ai.antigem.ui.components.ChatToastType.ERROR)
        }
    )

    init {
        store.bindQueue(viewModelScope, messageQueue::finished, messageQueue::rekey)
        viewModelScope.launch {
            store.currentConversation.collect {
                if (_contextSend.value?.let(::ownsContextSend) == false) contextSendJob?.cancel()
            }
        }
        viewModelScope.launch {
            // State changes wake the queue. Only a backend terminal event releases the next automatic send.
            merge(
                store.currentConversation, isCurrentChatActivelyRunning, isCurrentChatBackgroundActive,
                isStreaming, agentLoading, conversationError, queuedMessages, selectedModelId, enabledAgents,
                systemConnectionState, agyBackend.isReconnecting, agyBackend.readFailed, agyBackend.pendingSendChat, pendingApprovals,
                claudeAccount.state, claudeBackend.pendingPermissions, claudeBackend.isCompacting,
                openCodeBackend.state, openCodeBackend.pendingPermissions, codexBackend.state,
                codexBackend.pendingApprovals, dshBackend.state, dshBackend.pendingApprovals,
                kiroBackend.state, kiroBackend.pendingApprovals, kiroBackend.isCurrentChatActivelyRunning,
                localBackend.state, localBackend.engineBusy,
                agyBackend.queueTurn, claudeBackend.queueTurn, codexBackend.queueTurn,
                openCodeBackend.queueTurn, dshBackend.queueTurn, kiroBackend.queueTurn, localBackend.queueTurn
            ).conflate().collect { messageQueue.refresh() }
        }
    }

    init {
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.registerDefaultNetworkCallback(networkCallback)
        } catch (e: Exception) {
            android.util.Log.w("ChatViewModel", "Could not register network callback: ${e.message}")
        }

        agyBackend.start()
        if (isClaudeEnabled) claudeBackend.start()
        if (isOpenCodeEnabled) openCodeBackend.start()
        if (isCodexEnabled) codexBackend.start()
        if (isLocalEnabled) localBackend.start()
        if (isDshEnabled) dshBackend.start()
        if (isKiroEnabled) kiroBackend.start()
        // the first chat follows the new-chat agent (Antigravity's own start-up chat only fills in when it is AGY)
        if ((isClaudeEnabled || isOpenCodeEnabled || isCodexEnabled || isLocalEnabled || isDshEnabled || isKiroEnabled) && (newChatAgent.value != AgentKind.AGY || AgentKind.AGY !in enabledAgents.value)) startNewChat()
        claudeAccount.onAccountChanged = {
            claudeBackend.refreshInfo(force = true)
            viewModelScope.launch { claudeBackend.refreshSessions() }
        }
        claudeBackend.onTurnFinished = { claudeAccount.refreshUsage(force = false) }
        claudeAccount.onFreshUsage = { claudeBackend.dropLiveRateLimits() }
        claudeConfig.onSettingsChanged = {
            claudeBackend.refreshInfo(force = true)
            claudeBackend.loadChatDefaults()
        }
        // the "/" menus follow skill and plugin changes (Settings → each agent's Skills and Plugins pages)
        claudeConfig.onPluginsChanged = { claudeBackend.refreshInfo(force = true) }
        viewModelScope.launch {
            ai.antigem.data.skills.AgentSkillsClient.changes.collect { agent ->
                when (agent) {
                    AgentKind.CLAUDE -> {
                        claudeBackend.refreshInfo(force = true)
                        // turning a skill off or on writes Claude's settings.json: settings saved from the old copy would undo it
                        claudeConfig.loadSettings()
                    }
                    AgentKind.CODEX -> codexBackend.refreshSkills()
                    AgentKind.AGY -> ai.antigem.data.remote.SlashCommandsCache.refresh()
                    AgentKind.OPENCODE -> openCodeBackend.refreshSlashCommands()
                    AgentKind.LOCAL -> {}
                    AgentKind.DSH -> dshBackend.refreshSkills()
                    AgentKind.KIRO -> kiroBackend.refreshSkills()
                }
            }
        }
        claudeConfig.onCliChanged = { action, deleteData ->
            ai.antigem.data.local.LocalEnvironmentManager.ensureClaudeWrapper(getApplication())
            claudeAccount.refreshStatus()
            if (action != "uninstall") {
                claudeBackend.refreshInfo(force = true)
            } else if (deleteData) {
                claudeConfig.loadSettings()
                viewModelScope.launch { claudeBackend.refreshSessions() }
            }
        }
        if (isClaudeEnabled) claudeAccount.refreshStatus()
        // Claude goes through the same bridge as AGY: follow the bridge coming and going
        viewModelScope.launch {
            var wasOnline: Boolean? = null
            systemConnectionState.map { it.isBridgeOnline }.distinctUntilChanged().collect { online ->
                if (isOpenCodeEnabled && online && wasOnline == false) openCodeBackend.retryConnections()
                if (isCodexEnabled && online && wasOnline == false) codexBackend.retryConnections()
                if (isLocalEnabled && online && wasOnline == false) localBackend.retryConnections()
                if (isDshEnabled && online && wasOnline == false) dshBackend.retryConnections()
                if (isKiroEnabled && online && wasOnline == false) kiroBackend.retryConnections()
                if (isClaudeEnabled) {
                    if (online && wasOnline == false) {
                        claudeAccount.refreshStatus()
                        claudeBackend.retryConnections()
                    }
                    if (!online && wasOnline == true) claudeAccount.onBridgeOffline()
                }
                wasOnline = online
            }
        }
        // a chat hit "not logged in": the cached status is stale
        viewModelScope.launch {
            claudeBackend.needsLogin.filter { it }.collect { claudeAccount.refreshStatus() }
        }
        // models and slash commands could not load before Claude was reachable and signed in
        viewModelScope.launch {
            claudeAccount.state.map { it == ai.antigem.data.agent.claude.ClaudeStatus.READY }.distinctUntilChanged().filter { it }
                .collect { claudeBackend.refreshInfo(force = false) }
        }

        viewModelScope.launch {
            authPrefs.userEmail.collect { _userEmail.value = it }
        }

        viewModelScope.launch {
            authPrefs.projectId.collect { it?.let { p -> _projectId.value = p } }
        }

        viewModelScope.launch {
            authPrefs.subscriptionTier.collect { it?.let { t -> _tier.value = t } }
        }

        viewModelScope.launch {
            authPrefs.contextWindowLimit.collect { _contextWindowLimit.value = it }
        }

        viewModelScope.launch {
            authPrefs.summaryModelId.collect { _summaryModelIdPref.value = it }
        }

        viewModelScope.launch {
            authPrefs.isDevModeEnabled.collect { _isDevModeEnabled.value = it }
        }

    }

    fun getDraft(conversationId: String): androidx.compose.ui.text.input.TextFieldValue {
        return _conversationDrafts[conversationId] ?: androidx.compose.ui.text.input.TextFieldValue("")
    }

    fun setDraft(conversationId: String, value: androidx.compose.ui.text.input.TextFieldValue) {
        if (value.text.isEmpty()) {
            _conversationDrafts.remove(conversationId)
        } else {
            _conversationDrafts[conversationId] = value
        }
    }

    fun clearDraft(conversationId: String) {
        _conversationDrafts.remove(conversationId)
    }

    /** Read one transcript for an explicit content search without selecting it or changing the feed. */
    internal suspend fun loadHistoryMessages(chat: Conversation): List<ChatMessage> = when (chat.agent) {
        AgentKind.CLAUDE -> loadClaudeMessages(chat.id)
        AgentKind.OPENCODE -> loadOpenCodeMessages(chat.id)
        AgentKind.CODEX -> loadCodexMessages(chat.id)
        AgentKind.DSH -> loadDshMessages(chat.id)
        AgentKind.KIRO -> loadKiroMessages(chat.id)
        AgentKind.LOCAL -> loadLocalMessages(chat.id)
        AgentKind.AGY -> {
            val steps = agyHubClient.getCascadeTrajectorySteps(chat.id).getOrThrow()
            ai.antigem.domain.chat.TrajectoryEngine().ingestStepsDirect(steps, chat.id)
        }
    }

    fun addAttachment(attachment: ChatAttachment) {
        _attachments.value = _attachments.value + attachment
    }


    fun login() {
        loginToAgyHub()
    }

    fun logout() {
        logoutFromAgyHub()
        viewModelScope.launch {
            authPrefs.clearAuth()
        }
        _userEmail.value = null
        _projectId.value = "rising-fact-p41fc"
        _tier.value = "pro"
        agyBackend.resetQuotaState()
    }


    private var sharedConversationLoadJob: Job? = null
    private val _sharedBytes = MutableStateFlow(0L)
    val sharedBytes = _sharedBytes.asStateFlow()

    /**
     * A chat file another app opened or shared with AntiGem. It is imported only after the user agrees (a planted chat
     * is a prompt injection waiting for "continue"), and replaces a chat with the same id only after a second yes.
     */
    fun loadSharedConversationFromUri(context: Context, uri: Uri, name: String? = null) {
        cancelSharedConversationLoading()
        val app = context.applicationContext
        _isSharedConversationLoading.value = true
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var temp: File? = null
            try {
                val staged = withContext(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri) ?: error("Cannot open shared chat")
                    input.source().buffer().use { source ->
                        val archive = source.rangeEquals(0L, ZIP_HEADER)
                        val title = if (archive) {
                            source.request(64L * 1024)
                            archiveTitle(source.peek().readByteArray(minOf(source.buffer.size, 64L * 1024)))
                        } else null
                        val label = title ?: name ?: "chat"
                        if (!UserConfirm.ask(app, L.chat.viewModel.importThisChat,
                                L.chat.viewModel.titleWasOpenedInAntigemFrom(label), L.chat.viewModel.importChat)
                        ) return@withContext null
                        val dir = File(app.cacheDir, "incoming-chats").apply { mkdirs() }
                        val file = File.createTempFile("chat-", ".part", dir)
                        temp = file
                        stageSharedChat(source.inputStream(), file) { bytes ->
                            if (isActive) _sharedBytes.value = bytes
                        }
                        Triple(file, archive, label)
                    }
                }
                if (staged == null) {
                    AppToastHelper.showToast(L.chat.viewModel.theChatWasNotImported, ChatToastType.INFO)
                    return@launch
                }
                val (file, archive, label) = staged
                if (!archive) {
                    val preview = withContext(Dispatchers.IO) { SharedConversationData.index(file, label) }
                    _sharedConversationPreview.value = preview
                    temp = null // the viewer owns the file until dismissal
                    return@launch
                }

                // Never parse a rejected binary archive as JSONL. Only retry an unreachable bridge.
                val bridge = AuthPreferences.currentBridgeHttpUrl
                var result = agyBridgeService.restoreConversationArchive(file, bridge)
                val deadline = android.os.SystemClock.elapsedRealtime() + 60_000
                var told = false
                while (result.exceptionOrNull() is java.net.ConnectException &&
                    android.os.SystemClock.elapsedRealtime() < deadline) {
                    if (!told) {
                        told = true
                        AppToastHelper.showToast(L.chat.viewModel.waitingForTheLocalServerTo, ChatToastType.INFO)
                    }
                    delay(1_500)
                    result = agyBridgeService.restoreConversationArchive(file, bridge)
                }
                if (result.exceptionOrNull()?.message == "HTTP 409") {
                    if (!UserConfirm.ask(app, L.chat.viewModel.replaceTheExistingChat,
                            L.chat.viewModel.thisChatTitleIsAlreadyIn(label), L.common.replace)) {
                        AppToastHelper.showToast(L.chat.viewModel.theChatWasNotImported, ChatToastType.INFO)
                        return@launch
                    }
                    result = agyBridgeService.restoreConversationArchive(file, bridge, replace = true)
                }
                val restored = result.getOrThrow()
                ChatTails.forget(restored.id)
                val newConv = Conversation(
                    id = restored.id, title = restored.title,
                    updatedAt = System.currentTimeMillis(), createdAt = System.currentTimeMillis(),
                    stepCount = restored.stepsCount
                )
                _conversations.update { list -> listOf(newConv) + list.filter { it.id != restored.id } }
                AppToastHelper.showToast(
                    if (systemConnectionState.value.isReady) L.chat.viewModel.chatRestoredTitle(restored.title)
                    else L.chat.viewModel.chatRestoredTitleItOpensOnce(restored.title),
                    ChatToastType.SUCCESS
                )
                _isSharedConversationLoading.value = false
                withContext(Dispatchers.IO) { file.delete() }
                temp = null
                openRestoredWhenAgyReady(restored.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.e("ChatViewModel", "Failed to load shared conversation", e)
                AppToastHelper.showToast(L.chat.viewModel.failedToLoadSharedChatFile, ChatToastType.ERROR)
            } finally {
                if (sharedConversationLoadJob === currentCoroutineContext()[Job]) {
                    sharedConversationLoadJob = null
                    _isSharedConversationLoading.value = false
                }
                temp?.let { file -> withContext(NonCancellable + Dispatchers.IO) { file.delete() } }
            }
        }
        sharedConversationLoadJob = job
        job.start()
    }

    /**
     * A restored Antigravity chat can only be shown once the hub is up (its steps come from the hub): open it then.
     * Not if the user opened another existing chat meanwhile (it stays in the list).
     */
    private suspend fun openRestoredWhenAgyReady(id: String) {
        val before = store.currentConversation.value?.id
        val ready = withTimeoutOrNull(180_000) { systemConnectionState.first { it.isReady } } != null
        if (!ready) {
            withContext(Dispatchers.Main) {
                ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.antigravityHasNotStartedYetThe, ai.antigem.ui.components.ChatToastType.INFO)
            }
            return
        }
        val now = store.currentConversation.value
        val userMovedOn = now != null && now.id != before && now.title != "New Chat"
        if (userMovedOn) return
        // Replacing the open chat must not hit the "already active" fast path.
        if (now?.id == id && now.agent == AgentKind.AGY) agyBackend.detach()
        selectConversation(id, AgentKind.AGY)
    }

    fun cancelSharedConversationLoading() {
        sharedConversationLoadJob?.cancel()
        sharedConversationLoadJob = null
        _isSharedConversationLoading.value = false
        _sharedBytes.value = 0L
        dismissSharedConversation()
    }

    fun dismissSharedConversation() {
        val preview = _sharedConversationPreview.value ?: return
        _sharedConversationPreview.value = null
        viewModelScope.launch(Dispatchers.IO) { preview.discard() }
    }

    fun dismissIncomingMarkdownPreview() {
        _incomingMarkdownPreview.value = null
    }

    fun loadMarkdownFromUri(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var fileName: String? = null
                if (uri.scheme == "content") {
                    try {
                        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (nameIdx != -1) {
                                    fileName = cursor.getString(nameIdx)
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
                val resolvedName = fileName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.md"
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                _incomingMarkdownPreview.value = resolvedName to content
                withContext(Dispatchers.Main) {
                    ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.openedResolvedname(resolvedName), ai.antigem.ui.components.ChatToastType.SUCCESS)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to load markdown from URI $uri: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.failedToLoadMarkdownFile, ai.antigem.ui.components.ChatToastType.ERROR)
                }
            }
        }
    }

    fun openFileInIdeDirectly(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var fileName: String? = null
                if (uri.scheme == "content") {
                    try {
                        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (nameIdx != -1) {
                                    fileName = cursor.getString(nameIdx)
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
                val resolvedName = fileName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file.txt"
                val resolvedPath = if (uri.scheme == "file") uri.path ?: resolvedName else uri.toString()
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

                ai.antigem.data.daemon.IdeDaemonManager.openOrSelectTab(
                    path = resolvedPath,
                    name = resolvedName,
                    content = content,
                    isExternal = true
                )
                requestViewMode("IDE")
                withContext(Dispatchers.Main) {
                    ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.openedResolvednameInIde(resolvedName), ai.antigem.ui.components.ChatToastType.SUCCESS)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to open file in IDE from URI $uri: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    ai.antigem.ui.components.AppToastHelper.showToast(L.chat.viewModel.failedToOpenFileInIde, ai.antigem.ui.components.ChatToastType.ERROR)
                }
            }
        }
    }

    override fun onCleared() {
        _sharedConversationPreview.value?.discard()
        super.onCleared()
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
        agyBackend.dispose()
    }

    private companion object {
        val ZIP_HEADER = okio.ByteString.of(0x50, 0x4b, 0x03, 0x04)
        /** An image picked in Files on a remote bridge is downloaded to be shrunk only up to this size (else: path only). */
        const val MAX_IMAGE_DOWNLOAD_BYTES = 50L * 1024 * 1024
    }
}

private data class ExecutedToolResult(
    val output: String,
    val exitCode: Int,
    val durationMs: Long,
    val status: String
)
