package ai.antigem.ui.components

import ai.antigem.data.remote.PromptExpansion
import ai.antigem.data.remote.SlashCommandItem
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ThinkingPreference
import ai.antigem.i18n.L
import ai.antigem.ui.chat.ChatFeedItem
import ai.antigem.ui.chat.ChatFrame
import ai.antigem.ui.chat.PromptNavigator
import ai.antigem.ui.chat.SlashCommandOverlay
import ai.antigem.ui.chat.slashMatches
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ComposerOverlayTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bareSlashShowsGuideOnceAboveThePluginSection() {
        compose.setContent {
            MaterialTheme {
                ChatWindow(true, false, "slash-guide", AgentKind.CODEX) {
                    SlashCommandOverlay(
                        items = PromptExpansion.baseSlashItems(atStart = true), query = "",
                        runsOnTap = { false }, onPick = {}, onDismiss = {}
                    )
                }
            }
        }
        val guide = compose.onNodeWithText("/antigem", substring = true).assertIsDisplayed()
        val plugins = compose.onNodeWithText("/plu:").assertIsDisplayed()
        assertTrue(guide.fetchSemanticsNode().boundsInRoot.top < plugins.fetchSemanticsNode().boundsInRoot.top)
    }

    @Test fun exactSkillAppearsAboveDescriptionMatchesEvenWhenItLoadsLate() {
        val commands = List(12) { SlashCommandItem("cmd$it", "/cmd$it", "Use AntiGem", "command") }
        val skill = SlashCommandItem("antigem", "/antigem", "Ask about the app")
        var items by mutableStateOf(commands)
        var picked: SlashCommandItem? = null
        compose.setContent {
            MaterialTheme {
                ChatWindow(true, false, "slash-search", AgentKind.CODEX) {
                    Box(Modifier.height(240.dp)) {
                        SlashCommandOverlay(
                            items = slashMatches(items, "antigem"), query = "antigem",
                            runsOnTap = { false }, onPick = { picked = it }, onDismiss = {}
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("/cmd0").assertIsDisplayed()
        compose.runOnIdle { items = commands + skill }
        compose.onNodeWithText("/antigem").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(skill, picked) }
    }

    @Test fun slashCoversNewChatPickerAndKeepsTheSameInputEdge() {
        var fresh by mutableStateOf(false)
        var open by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                ChatWindow(true, false, "picker", AgentKind.CODEX) {
                    val draft = rememberTextFieldState("/")
                    ChatFrame(
                        expanded = false,
                        listState = rememberLazyListState(),
                        header = {},
                        footer = {
                            ChatInputBar(
                                selectedModel = AiModel("test", "Test"), agent = AgentKind.CODEX,
                                quota = null, thinkingPreference = ThinkingPreference(), textFieldState = draft,
                                onOpenModelSelector = {}, onOpenThinkingSelector = {},
                                isStreaming = false, onSendMessage = {}, onStopStreaming = {},
                                accessories = {
                                    if (fresh) Spacer(Modifier.fillMaxWidth().height(48.dp).testTag("agent-picker"))
                                }
                            )
                        },
                        suggestions = {
                            if (open) SlashCommandOverlay(
                                items = listOf(SlashCommandItem("context", "/context", "Window usage", "app")),
                                query = "", runsOnTap = { false }, onPick = {}, onDismiss = { open = false },
                                modifier = Modifier.testTag("commands")
                            )
                        }
                    ) { }
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val inputBounds = field.fetchSemanticsNode().boundsInRoot
        val commands = compose.onNodeWithTag("commands")
        compose.runOnIdle { open = true }
        val existingChat = commands.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { open = false; fresh = true }
        val picker = compose.onNodeWithTag("agent-picker")
        picker.assertIsDisplayed()
        compose.runOnIdle { open = true }
        picker.assertDoesNotExist()
        assertEquals(existingChat, commands.fetchSemanticsNode().boundsInRoot)
        assertEquals(inputBounds, field.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription(L.common.close).performClick()
        picker.assertIsDisplayed()
    }

    @Test fun commandsCoverHeaderAndFollowFooterWithoutConsumingIt() {
        var open by mutableStateOf(false)
        var footer by mutableStateOf(144.dp)
        compose.setContent {
            MaterialTheme {
                ChatWindow(true, false, "slash", AgentKind.CODEX) {
                    ChatFrame(
                        expanded = false,
                        listState = rememberLazyListState(),
                        header = { Spacer(Modifier.fillMaxWidth().height(96.dp).testTag("header")) },
                        footer = { Spacer(Modifier.fillMaxWidth().height(footer).testTag("footer")) },
                        suggestions = {
                            if (open) SlashCommandOverlay(
                                items = listOf(SlashCommandItem("context", "/context", "Window usage", "app")),
                                query = "", runsOnTap = { false }, onPick = {}, onDismiss = { open = false },
                                modifier = Modifier.testTag("commands")
                            )
                        }
                    ) { }
                }
            }
        }
        val header = compose.onNodeWithTag("header").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { open = true }
        fun checkBounds() {
            val commands = compose.onNodeWithTag("commands").fetchSemanticsNode().boundsInRoot
            val input = compose.onNodeWithTag("footer").fetchSemanticsNode().boundsInRoot
            assertTrue(commands.top < header.bottom)
            assertEquals(input.top, commands.bottom, 1f)
        }
        checkBounds()
        compose.runOnIdle { footer = 198.dp }
        checkBounds()
        compose.onNodeWithContentDescription(L.common.close).performClick()
        compose.onNodeWithTag("commands").assertDoesNotExist()
    }

    @Test fun detailsCanReopenAndPromptPicksResolveByKeyAfterPaging() {
        fun prompt(id: Int) = ChatFeedItem.User(ChatMessage(
            id = id.toString(), conversationId = "sample", role = MessageRole.USER, content = "Prompt $id"
        ))
        var rows by mutableStateOf(List(5) { prompt(it + 1) })
        var context by mutableStateOf(false)
        var refreshes = 0
        lateinit var list: LazyListState
        compose.setContent {
            MaterialTheme {
                ChatWindow(true, false, "sample", AgentKind.CODEX) {
                    list = rememberLazyListState()
                    LazyColumn(Modifier.height(96.dp), state = list) {
                        items(rows.size) { Spacer(Modifier.fillMaxWidth().height(120.dp)) }
                    }
                    PromptNavigator(list, rows, Modifier.align(Alignment.Center))
                    AgentControlMenu(AgentKind.CODEX) {
                        Action("Details", Icons.Outlined.DataUsage) { context = true }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { AgentControlsButton(48.dp) }
                    ContextDropdown(context, { context = false }, { refreshes++ }) {
                        ContextTokenRow("Files", "1,024")
                    }
                }
            }
        }
        val sliders = compose.onNodeWithContentDescription("${AgentKind.CODEX.label()} · ${L.common.options}")
        sliders.performClick()
        compose.onNodeWithText("Details").performClick()
        compose.onNodeWithText("Files").assertIsDisplayed()
        compose.onNodeWithContentDescription(L.common.refresh).performClick()
        compose.onNodeWithContentDescription(L.common.close).performClick()
        sliders.performClick()
        compose.onNodeWithText(L.chat.promptNav.prompts).performClick()
        compose.onNodeWithText("Prompt 2").assertIsDisplayed()
        compose.runOnIdle { rows = listOf(prompt(0)) + rows }
        compose.onNodeWithText("Prompt 2").performClick()
        compose.runOnIdle {
            assertEquals(1, refreshes)
            assertEquals(2, list.firstVisibleItemIndex)
        }
    }
}
