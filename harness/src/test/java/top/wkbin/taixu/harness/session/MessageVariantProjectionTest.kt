package top.wkbin.taixu.harness.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.wkbin.taixu.core.database.HarnessEntryHeader
import top.wkbin.taixu.harness.AssistantText
import top.wkbin.taixu.harness.HarnessTool
import top.wkbin.taixu.harness.ToolCall
import top.wkbin.taixu.harness.UserMessage

class MessageVariantProjectionTest {

    private fun header(
        seq: Long,
        id: String,
        parent: String?,
        type: String,
        custom: String?,
        entryType: String = "message",
    ) = HarnessEntryHeader(
        sequence = seq,
        id = id,
        parentId = parent,
        createdAt = seq,
        entryType = entryType,
        customType = custom,
    )

    @Test
    fun `assistant siblings under one user message form answer variants`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "a1", "u1", "message", "assistant"),
            header(3, "a2", "u1", "message", "assistant"),
        )
        val messages = listOf(
            UserMessage("u1", 1, "hi"),
            AssistantText("a1", 2, "first"),
        )
        val map = MessageVariantProjection.switchers(headers, messages)
        val switcher = map["a1"]!!
        assertEquals(2, switcher.count)
        assertEquals(1, switcher.index)
        assertNull(switcher.prevRootId)
        assertEquals("a2", switcher.nextRootId)

        val activeSecond = MessageVariantProjection.switchers(
            headers,
            listOf(UserMessage("u1", 1, "hi"), AssistantText("a2", 3, "second")),
        )
        assertEquals(2, activeSecond["a2"]!!.index)
        assertEquals("a1", activeSecond["a2"]!!.prevRootId)
    }

    @Test
    fun `recall entry between user message and first answer keeps variants grouped`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "recall1", "u1", "recall_context", "recall", entryType = "recall_context"),
            header(3, "a0", "recall1", "message", "assistant"),
            header(4, "a1", "u1", "message", "assistant"),
        )
        val messages = listOf(
            UserMessage("u1", 1, "hi"),
            AssistantText("a0", 3, "first"),
        )
        val switcher = MessageVariantProjection.switchers(headers, messages)["a0"]!!
        assertEquals(2, switcher.count)
        assertEquals(1, switcher.index)
        assertEquals("a1", switcher.nextRootId)
        assertEquals("a0", MessageVariantProjection.latestLeaf("a0", headers))
        assertEquals("a1", MessageVariantProjection.latestLeaf("a1", headers))
    }

    @Test
    fun `edited user message siblings form user message variants`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "u2", null, "message", "user"),
            header(3, "a2", "u2", "message", "assistant"),
        )
        val messages = listOf(
            UserMessage("u2", 2, "edited"),
            AssistantText("a2", 3, "reply"),
        )
        val switcher = MessageVariantProjection.switchers(headers, messages)["u2"]!!
        assertEquals(2, switcher.count)
        assertEquals(2, switcher.index)
        assertEquals("u1", switcher.prevRootId)
        assertNull(switcher.nextRootId)
        assertEquals("a2", MessageVariantProjection.latestLeaf("u2", headers))
        assertEquals("u1", MessageVariantProjection.latestLeaf("u1", headers))
    }

    @Test
    fun `single attempt yields no switcher`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "a1", "u1", "message", "assistant"),
        )
        val map = MessageVariantProjection.switchers(
            headers,
            listOf(UserMessage("u1", 1, "hi"), AssistantText("a1", 2, "only")),
        )
        assertEquals(0, map.size)
    }

    @Test
    fun `subagent lane entries are excluded from main line variants and target leaves`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "a1", "u1", "message", "assistant"),
            header(3, "a2", "u1", "message", "assistant"),
            header(4, "sub1", "u1", "message", "assistant"),
        )
        val excluded = setOf("sub1")
        val messages = listOf(UserMessage("u1", 1, "hi"), AssistantText("a1", 2, "first"))
        val switcher = MessageVariantProjection.switchers(headers, messages, excluded)["a1"]!!
        assertEquals(2, switcher.count)
        assertEquals("a2", switcher.nextRootId)
        assertNull(MessageVariantProjection.latestLeaf("sub1", headers, excluded))
        assertEquals("a2", MessageVariantProjection.latestLeaf("u1", headers, excluded))
    }

    @Test
    fun `cycle in headers does not overflow and latestLeaf keeps max sequence`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "a1", "u1", "message", "assistant"),
            header(3, "a2", "a1", "message", "assistant"),
        ).map { if (it.id == "a1") it.copy(parentId = "a2") else it }
        assertEquals("a2", MessageVariantProjection.latestLeaf("a1", headers))
    }

    @Test
    fun `pure tool call answer keeps answer variant entry`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "t1", "u1", "message", "tool_call"),
            header(3, "t2", "u1", "message", "tool_call"),
        )
        val tool = HarnessTool.values().first()
        val messages = listOf(UserMessage("u1", 1, "run"), ToolCall("t1", 2, tool))
        val switcher = MessageVariantProjection.switchers(headers, messages)["t1"]!!
        assertEquals(2, switcher.count)
        assertEquals(1, switcher.index)
        assertEquals("t2", switcher.nextRootId)
    }

    @Test
    fun `control entries between anchor and tool call roots are traversed`() {
        val headers = listOf(
            header(1, "u1", null, "message", "user"),
            header(2, "c1", "u1", "custom", "compaction", entryType = "compaction"),
            header(3, "a1", "c1", "message", "assistant"),
            header(4, "a2", "u1", "message", "assistant"),
        )
        val messages = listOf(UserMessage("u1", 1, "hi"), AssistantText("a1", 3, "first"))
        val switcher = MessageVariantProjection.switchers(headers, messages)["a1"]!!
        assertEquals(2, switcher.count)
        assertEquals("a2", switcher.nextRootId)
    }
}
