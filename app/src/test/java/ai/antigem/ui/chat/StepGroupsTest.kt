package ai.antigem.ui.chat

import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import ai.antigem.ui.components.MarkdownBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StepGroupsTest {
    private val screenshot = ChatAttachment(name = "screen.png", path = "/screen.png", isImage = true)
    private val execute = ToolCall(
        name = "execute", toolType = ToolType.MCP, command = "capture()", status = "SUCCESS",
        images = listOf(screenshot)
    )

    private fun rows(vararg blocks: MarkdownBlock) = blocks.mapIndexed { index, block ->
        ChatFeedItem.AssistantBlock("reply", index, block, isFirst = index == 0, isLast = index == blocks.lastIndex)
    }

    @Test fun screenshotAndSurroundingThoughtsFoldTogetherAndReopenInOrder() {
        val steps = rows(
            MarkdownBlock.AgentThought("Check the screen"),
            MarkdownBlock.AgentTool(execute),
            MarkdownBlock.AgentThought("Review the result")
        )
        val folded = StepGroups.apply(steps, enabled = true, minSteps = 2, expandedKeys = emptySet(), messages = emptyList())
        val group = folded.single() as ChatFeedItem.StepGroup
        assertEquals(steps, group.steps)

        val opened = StepGroups.apply(steps, enabled = true, minSteps = 2, expandedKeys = setOf(group.key), messages = emptyList())
        assertEquals(steps, opened.drop(1))
    }

    @Test fun consecutiveImageToolsMeetTheFoldThresholdWithoutThoughts() {
        val read = ToolCall(name = "read_image", toolType = ToolType.VIEW_FILE, command = screenshot.path,
            status = "SUCCESS", images = listOf(screenshot))
        val steps = rows(MarkdownBlock.AgentTool(execute), MarkdownBlock.AgentTool(read))
        val folded = StepGroups.apply(steps, enabled = true, minSteps = 2, expandedKeys = emptySet(), messages = emptyList())
        assertEquals(steps, (folded.single() as ChatFeedItem.StepGroup).steps)
    }

    @Test fun standaloneImagesDecisionsAndNoticesStayOutsideGroups() {
        val tool = execute.copy(images = emptyList())
        for (call in listOf(
            tool.copy(toolType = ToolType.GENERATE_IMAGE),
            tool.copy(output = "data:image/png;base64,AA=="),
            tool.copy(output = "file:///result.png"),
            tool.copy(status = "PENDING_APPROVAL"),
            tool.copy(status = "AWAITING_CHOICE"),
            tool.copy(toolType = ToolType.ASK_CHOICE),
            tool.copy(toolType = ToolType.SYSTEM_NOTIFICATION),
            tool.copy(name = "system_notice")
        )) {
            assertFalse(call.toString(), StepGroups.isStep(rows(MarkdownBlock.AgentTool(call)).single()))
        }
    }
}
