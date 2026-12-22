package ai.antigem.data.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AntiGemGuideTest {
    private val docs = linkedMapOf(
        "references/app.md" to "## Chat\nChoose a model in the composer.",
        "references/settings.md" to """
            ## Settings → Agents → Claude Code → Permission rules
            - Allowed commands
            ## Settings → Agents → Codex → Permissions
            - Permission mode (search terms: sandbox ask auto)
        """.trimIndent(),
        "SKILL.md" to "# AntiGem"
    )

    @Test fun onlyALeadingCommandLoadsTheGuideAndPreservesTheDraft() {
        val typed = "  /AntiGem How do I use /compact?\nKeep \"this\" & <that>."
        assertEquals("How do I use /compact?\nKeep \"this\" & <that>.", AntiGemGuide.question(typed))
        val outgoing = PromptExpansion.withGuide(typed, "Read ~/guide/SKILL.md")
        assertTrue(outgoing.contains("Read ~/guide/SKILL.md"))
        assertTrue(outgoing.contains("How do I use /compact?"))
        assertEquals(typed, PromptExpansion.collapse(outgoing))
        assertEquals(listOf(2..9), PromptExpansion.commandRanges(typed))
        assertEquals("", AntiGemGuide.question("/antigem"))
        for (other in listOf("What is /antigem", "/antigem-test", "/antigem/project", "x/antigem", "/antigem:other")) {
            assertNull(AntiGemGuide.question(other))
        }
    }

    @Test fun aPreexistingCustomCommandStillWins() {
        val old = CustomSlashCommand("antigem", expansion = "old command")
        CustomSlashCommands.commands.add(old)
        try {
            assertNull(AntiGemGuide.question("/antigem hello"))
            assertTrue(PromptExpansion.expand("/antigem hello").contains(old.expansion))
        } finally {
            CustomSlashCommands.commands.remove(old)
        }
    }

    @Test fun offlineAnswerIncludesTheCorrectAgentPathWithinBudget() {
        val excerpt = AntiGemGuide.excerpts(docs, "Where is the Codex sandbox?", 275)
        assertTrue(excerpt.contains("Settings → Agents → Codex → Permissions"))
        assertTrue(excerpt.contains("Permission mode"))
        assertFalse(excerpt.contains("Claude Code"))
        assertTrue(excerpt.length <= 275)
    }

    @Test fun documentsAndVerifiedPathsLastOnlyForThisProcessAndHost() = runBlocking {
        val cache = AntiGemGuide.ProcessCache()
        assertSame(docs, cache.files { docs })
        assertSame(docs, cache.files { error("assets already loaded") })
        assertEquals("phone", cache.path("phone") { "phone" })
        assertEquals("pc", cache.path("pc") { "pc" })
        assertEquals("phone", cache.path("phone") { error("already published") })
        val restarted = AntiGemGuide.ProcessCache()
        assertEquals("updated", restarted.path("phone") { "updated" })
    }

    @Test fun overlappingRequestsShareTheFirstSuccessfulSync() = runBlocking {
        val cache = AntiGemGuide.ProcessCache()
        val ready = CompletableDeferred<String>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.path("pc") { ready.await() } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { cache.path("pc") { error("duplicate sync") } }
        ready.complete("verified")
        assertEquals("verified", first.await())
        assertEquals("verified", second.await())
    }

    @Test fun failedAndCancelledSyncsCanBeRetried() = runBlocking {
        val cache = AntiGemGuide.ProcessCache()
        assertNull(cache.path("pc") { null })
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            cache.path("pc") { kotlinx.coroutines.awaitCancellation() }
        }
        pending.cancelAndJoin()
        assertEquals("ready", cache.path("pc") { "ready" })
    }

    @Test fun publishReusesFilesRepairsMissingReferencesAndIsolatesVersions() = runBlocking {
        val disk = mutableMapOf<String, String>()
        var writes = 0
        suspend fun sync() = AntiGemGuide.publish(docs, { path, _ -> disk[path] }) { path, text ->
            writes++
            disk[path] = text
            true
        }
        val skill = requireNotNull(sync())
        assertTrue(skill.startsWith("~/.antigem/guides/") && skill.endsWith("/antigem/SKILL.md"))
        assertEquals(skill, sync())
        assertEquals(3, writes)
        disk.remove(skill.substringBeforeLast('/') + "/references/app.md")
        assertEquals(skill, sync())
        assertEquals(4, writes)
        docs["references/settings.md"] = "A new setting"
        assertNotEquals(skill, requireNotNull(sync()))
        assertEquals(6, disk.size)
    }

    @Test fun neverAdvertiseAnUnreadableOrConflictingPath() = runBlocking {
        assertNull(AntiGemGuide.publish(docs, { _, _ -> null }) { _, _ -> true })
        assertNull(AntiGemGuide.publish(docs, { _, _ -> null }) { _, _ -> false })
        assertNull(AntiGemGuide.publish(docs, { _, _ -> "other data" }) { _, _ -> error("must not overwrite") })
    }
}
