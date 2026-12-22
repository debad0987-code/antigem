package ai.antigem.ui.settings.search

import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.settings.navigation.SettingsAvailability
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class SettingsSearchRefreshTest {
    @get:Rule val compose = createComposeRule()

    @Test fun serverRefreshKeepsSearchUsableWithoutReopening() {
        val access = SettingsAvailability(
            agents = setOf(AgentKind.AGY), developer = false, remote = true,
            localInstalled = false, jarvisEnabled = false, voiceAssistant = false
        )
        var servers by mutableStateOf(listOf("PluginsExampleOld", "TerminalExample"))
        var published = false
        var lostIndex = false
        compose.setContent {
            val load = rememberSettingsIndex(access, requested = true, names = { servers }, retry = 0)
            // Record even a single empty frame, regardless of how fast the refresh finishes.
            SideEffect {
                if (load.index != null) published = true
                else if (published) lostIndex = true
            }
            MaterialTheme {
                SettingsSearchScreen(
                    rememberSettingsSearchState(), load.index, remember { SettingsSearchNav() },
                    ready = true, failed = load.failed, retry = {}, onOpen = {}, onClose = {}
                )
            }
        }
        fun awaitResult(title: String) {
            compose.waitUntil(10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        }

        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("pluginsexample")
        awaitResult("PluginsExampleOld")
        compose.runOnIdle { servers = listOf("PluginsExampleNew", "TerminalExample") }
        awaitResult("PluginsExampleNew")
        compose.onNodeWithText("PluginsExampleOld").assertDoesNotExist()
        field.performTextReplacement("terminalexample")
        awaitResult("TerminalExample")
        compose.runOnIdle { assertFalse("Refresh discarded the working index", lostIndex) }
    }
}
