package ai.antigem.data.agent.codex

import android.app.Application
import android.util.Log
import ai.antigem.data.agent.AgentTeamLinks
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.claude.BridgeStartup
import ai.antigem.data.checkpoint.ProjectCheckpoints
import ai.antigem.data.context.GlobalContext
import ai.antigem.data.daemon.IdeDaemonManager
import ai.antigem.data.files.AttachedFiles
import ai.antigem.data.files.FileExplorerApi
import ai.antigem.data.media.InlineMediaStore
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import ai.antigem.data.remote.McpDeviceId
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.ui.chat.ChatPerf
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/** Android-owned bridge transport binding for [CodexBridgeClient]. */
class AndroidCodexBridgeTransport(
    private val bridge: AgyBridgeService = AgyBridgeService.instance
) : CodexBridgeTransport {
    override val httpClient: OkHttpClient get() = bridge.client
    override val wsClient: OkHttpClient get() = bridge.wsClient
    override fun baseHttpUrl(): String = AuthPreferences.currentBridgeHttpUrl
    override val perfEnabled: Boolean get() = ChatPerf.on
    override fun perfNet(what: String, size: Long, fetchMs: Long, decodeMs: Long) {
        ChatPerf.net(what, size, fetchMs, decodeMs)
    }
}

fun androidCodexBridgeClient(bridge: AgyBridgeService = AgyBridgeService.instance): CodexBridgeClient =
    CodexBridgeClient(AndroidCodexBridgeTransport(bridge))

/** Android-owned host callbacks for [CodexChatBackend], retaining all phone behaviors. */
class AndroidCodexBackendHost(private val application: Application) : CodexBackendHost {
    override val supportsAsyncQuestions: Boolean get() = true
    override fun storeDataUri(dataUri: String): String = InlineMediaStore.storedDataUri(dataUri)
    override fun rawFileUrl(path: String): String = FileExplorerApi.rawUrl(path)
    override fun mimeOf(path: String): String = AttachedFiles.mimeOf(path)
    override fun logWarn(tag: String, message: String) { Log.w(tag, message) }
    override fun isBridgeStartingUp(): Boolean = BridgeStartup.isStartingUp()
    override fun markBridgeReached() { BridgeStartup.markReached() }
    override fun defaultWorkspacePath(): String? = IdeDaemonManager.activeProject.value?.path
    override fun base64Of(attachment: ChatAttachment): String? = InlineMediaStore.base64Of(attachment)

    override fun onThreadAdopted(oldId: String, newId: String, isProviderMove: Boolean) {
        val gc = GlobalContext
        if (isProviderMove) {
            gc.markSent(newId, gc.fingerprint())
        } else if (gc.firstMessageBody() != null) {
            gc.markSent(newId, gc.fingerprint())
            gc.forget(oldId)
        }
        AttachedFiles.moveCopies(application, oldId, newId)
    }

    override fun beforeTurnInBackground(threadId: String, workspaceUri: String, clientId: String, text: String) {
        ProjectCheckpoints.beforeTurnInBackground(AgentKind.CODEX, threadId, workspaceUri, clientId, text)
    }

    override suspend fun beforePromptCheckpoint(
        threadId: String,
        workspaceUri: String,
        clientId: String,
        text: String,
        immediate: Boolean
    ): (suspend (turnId: String) -> Unit)? {
        val deferred = ProjectCheckpoints.beforePrompt(AgentKind.CODEX, threadId, workspaceUri, clientId, text, immediate)
            ?: return null
        return { turnId -> deferred.await()?.let { ProjectCheckpoints.bind(workspaceUri, it, turnId) } }
    }

    override fun teamThreadSetup(threadId: String): CodexChatBackend.TeamThreadSetup? =
        AgentTeamLinks.codex?.invoke(threadId)

    override fun isLocalAppMcpEndpoint(url: String?): Boolean = McpDeviceId.isAppEndpoint(url)
    override fun isMcpDeviceIdHeader(name: String): Boolean = McpDeviceId.isHeader(name)
    override val perfEnabled: Boolean get() = ChatPerf.on
    override fun perfMark(stage: String, detail: String, id: String?) { ChatPerf.mark(stage, detail, id) }
    override fun perfEmitted(ns: Long, count: Int) { ChatPerf.emitted(ns, count) }
}

fun androidCodexBackend(
    application: Application,
    backendScope: CoroutineScope,
    store: ChatSessionStore,
    prefs: CodexPreferences,
    client: CodexBridgeClient = androidCodexBridgeClient(),
    rememberChoices: Boolean = true,
    skipQuestions: Boolean = false,
    toolPreviews: Boolean = false
): CodexChatBackend = CodexChatBackend(
    backendScope = backendScope,
    store = store,
    prefs = prefs,
    client = client,
    host = AndroidCodexBackendHost(application),
    rememberChoices = rememberChoices,
    skipQuestions = skipQuestions,
    toolPreviews = toolPreviews
)
