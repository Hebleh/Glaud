package app.glaud.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkdownTest {
    @Test
    fun parsesWhatSummariesContain() {
        val blocks = parseMarkdown("## Overview:\n\nText here.\n* **Cell:** small\n  - nested\n1. First\n- [ ] Read chapter 7\n- [x] Done")
        assertEquals(
            listOf(
                Block.Heading(2, "Overview"), Block.Paragraph("Text here."), Block.Item("•", 0, "**Cell:** small"),
                Block.Item("•", 1, "nested"), Block.Item("1.", 0, "First"), Block.Item("☐", 0, "Read chapter 7"), Block.Item("☑", 0, "Done"),
            ),
            blocks,
        )
    }

    @Test
    fun stylesTextAndLeavesFormulasAlone() {
        assertEquals("Cell: small and code", inline("**Cell:** *small* and `code`").text)
        assertEquals("a * b * c = 2*x*y", inline("a * b * c = 2*x*y").text)
    }
}
