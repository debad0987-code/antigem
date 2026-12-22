package ai.antigem.ui.chat

import ai.antigem.data.remote.SlashCommandItem
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class ComposerCommandsTest {
    @Test fun guideOutranksCommandsThatMentionAntiGem() {
        val plugin = SlashCommandItem("plu", "/plu:", "Use a custom AntiGem plugin", "plugin")
        val guide = SlashCommandItem("antigem", "/antigem", "Ask about the app")
        val other = SlashCommandItem("help", "/help", "Show available commands", "command")
        val items = listOf(plugin, other, guide)
        assertEquals(items, slashMatches(items, ""))
        assertEquals(listOf(guide, plugin), slashMatches(items, "AntiGem"))
        assertEquals(listOf(guide, plugin), slashMatches(items, "anti"))
        assertTrue(slashMatches(items, "unrelated").isEmpty())
    }

    @Test fun skillNamesRankAcrossSectionsAndNamespaces() {
        val description = SlashCommandItem("inspect", "/inspect", "Review changes", "custom")
        val partial = SlashCommandItem("preview", "/preview", "Display changes", "app")
        val prefix = SlashCommandItem("review-code", "/review-code", "Check code", "command")
        val nested = SlashCommandItem("team:review", "/team:review", "Check a patch", pluginName = "Toolbox")
        val exact = SlashCommandItem("review", "/review", "Check a diff")
        val items = listOf(description, partial, prefix, nested, exact)
        assertEquals(listOf(exact, nested, prefix, partial, description), slashMatches(items, "review"))
        assertEquals(listOf(nested), slashMatches(items, "team:rev"))
        assertEquals(listOf(nested), slashMatches(items, "toolbox"))
    }

    @Test fun pluginBrowserKeepsTitleMatchesAndRanksTheTypedSkillFirst() {
        val titleMatch = SlashCommandItem("publish", "/plu:demo:publish", "Share a file", "plugin")
        val exact = SlashCommandItem("upload", "/plu:demo:upload", "Send a file", "plugin")
        val items = listOf(titleMatch, exact)
        assertEquals(items, slashMatches(items, "plu:demo:"))
        assertEquals(listOf(exact, titleMatch), slashMatches(items, "plu:demo:upload"))
    }

    @Test fun slashRequiresAnUnselectedFinalWord() {
        assertEquals(SlashTrigger(2, "plan", true), slashTrigger("  /plan", TextRange(7)))
        assertNull(slashTrigger("a/b", TextRange(3)))
        assertNull(slashTrigger("/plan x", TextRange(7)))
        assertNull(slashTrigger("/plan", TextRange(2, 5)))
        assertNull(slashTrigger("/plan", TextRange(2)))
    }

    @Test fun mentionsReplaceOnlyTheSpanAndKeepTheSuffix() {
        val field = TextFieldValue("read @fi now", TextRange(8))
        val token = requireNotNull(mentionTrigger(field.text, field.selection))
        assertEquals("fi", token.query)
        val next = field.insertComposerText(mentionText("/a/src/file", "/a/"), TextRange(token.index, token.end))
        assertEquals("read @src/file  now", next.text)
        assertEquals(TextRange(15), next.selection)
        assertNull(mentionTrigger("a@b.net", TextRange(7)))
        assertNull(mentionTrigger("@a", TextRange(0, 2)))
    }

    @Test fun quoteIsVisibleAndNeverReplacesAnImeTransaction() {
        val composing = TextFieldValue("東京", TextRange(2), TextRange(0, 2))
        assertSame(composing, composing.insertComposerText("x"))
        val value = TextFieldValue(" x ", TextRange(2, 1)).insertComposerText(replyQuote("first\nsecond"))
        assertEquals(" > first\n> second\n\n ", value.text)
    }
}
