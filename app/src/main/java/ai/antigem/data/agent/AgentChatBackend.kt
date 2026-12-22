package ai.antigem.data.agent

import ai.antigem.domain.model.AgentKind
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import kotlinx.coroutines.flow.StateFlow

/** Chat lifecycle every agent backend (Antigravity, Claude Code) implements. */
interface AgentChatBackend {
    val kind: AgentKind
    val conversations: StateFlow<List<Conversation>>
    val currentConversation: StateFlow<Conversation?>
    val messages: StateFlow<List<ChatMessage>>
    /** Live commands for the selected chat, independent of history and the feed window. */
    val runningCommands: StateFlow<List<RunningCommand>> get() = noCommands
    /** True means the request was accepted. Only an agent event or snapshot confirms exit. */
    suspend fun killRunningCommand(command: RunningCommand): Boolean = false
    val isStreaming: StateFlow<Boolean>
    /** Only a live, interruptible reply has a token. The queue waits for idle before sending again. */
    val queueTurn: StateFlow<QueueTurn?>
    suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean
    val isLoadingConversation: StateFlow<Boolean>
    val conversationError: StateFlow<String?>

    /** A suspended, unsent chat must attach its original local id without fetching a transcript. */
    fun startNewChat(draft: Conversation? = null)
    fun selectConversation(id: String)
    fun sendMessage(content: String, delivery: ai.antigem.data.agent.queue.QueueDelivery? = null)
    fun stopStreaming()
    fun deleteConversation(id: String)
    fun forkConversation(id: String)
    fun retryConnections()
    fun onAppForegrounded()

    /**
     * The id a project checkpoint of this user [message] was saved under (see ProjectCheckpoints.beforeTurn), or null
     * when the message has none.
     */
    fun checkpointKey(message: ChatMessage): String? = message.checkpointKey

    /**
     * Chat [id] (the open one) has older messages that are not loaded: a long chat opens on its newest part, and the
     * chat screen asks for more with [loadOlder] when its list comes near the top of what is loaded.
     */
    fun hasOlderHistory(id: String): Boolean = false

    /** Loads older messages of the open chat (they come before the loaded ones in [messages]); does nothing when there are none or a load runs. */
    fun loadOlder() {}

    /**
     * The open chat holds much more than its newest part (it was scrolled far up, or it ran for hours): back to that
     * part, so its memory does not keep growing. The chat screen calls it while it shows the end of the chat and no
     * reply runs; does nothing when the chat is small, busy or loading.
     */
    fun trimToNewest() {}

    /**
     * A card of the open chat whose output came cut ([ToolCall.detailPending]: a preview, or Antigravity's step without
     * its detail) was opened: read that one result in full and show it. Does nothing for an agent without previews.
     */
    fun requestToolDetail(toolCall: ai.antigem.domain.model.ToolCall) {}
}
