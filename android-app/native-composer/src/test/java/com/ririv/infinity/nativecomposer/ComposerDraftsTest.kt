package com.ririv.infinity.nativecomposer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ComposerDraftsTest {
    @Test
    fun draftsRemainIndependentAcrossThreadsAndRestoration() {
        val drafts = ComposerDrafts()
        drafts.replace("a", ComposerDrafts.Content("会话一"))
        drafts.replace("b", ComposerDrafts.Content("会话二"))
        val restored = ComposerDrafts(drafts.checkpoint())
        assertEquals("会话一", restored.read("a").content.text)
        assertEquals("会话二", restored.read("b").content.text)
    }

    @Test
    fun completionDoesNotClearLaterInputOrOtherThread() {
        val drafts = ComposerDrafts()
        drafts.replace("a", ComposerDrafts.Content("提交内容"))
        val submission = drafts.begin("a", "editor-a")
        drafts.replace("a", ComposerDrafts.Content("后续输入"))
        drafts.replace("b", ComposerDrafts.Content("另一个会话"))
        assertTrue(drafts.finish(submission.id, true) is ComposerDrafts.Completion.Retained)
        assertEquals("后续输入", drafts.read("a").content.text)
        assertEquals("另一个会话", drafts.read("b").content.text)
    }

    @Test
    fun completionClearsExactlyTheAcceptedDraft() {
        val drafts = ComposerDrafts()
        drafts.replace("a", ComposerDrafts.Content("待发送"))
        val failed = drafts.begin("a", "editor-a")
        assertTrue(drafts.finish(failed.id, false) is ComposerDrafts.Completion.Retained)
        assertEquals("待发送", drafts.read("a").content.text)
        val successful = drafts.begin("a", "editor-a")
        val completed = drafts.finish(successful.id, true) as ComposerDrafts.Completion.Cleared
        assertEquals("editor-a", completed.submission.editorId)
        assertEquals("", drafts.read("a").content.text)
    }

    @Test
    fun typingBackToTheSameTextStillCountsAsANewDraft() {
        val drafts = ComposerDrafts()
        drafts.replace("a", ComposerDrafts.Content("同一段文字"))
        val submission = drafts.begin("a", "editor-a")
        drafts.replace("a", ComposerDrafts.Content("修改"))
        drafts.replace("a", ComposerDrafts.Content("同一段文字"))
        assertTrue(drafts.finish(submission.id, true) is ComposerDrafts.Completion.Retained)
        assertEquals("同一段文字", drafts.read("a").content.text)
    }

    @Test
    fun interruptedProcessRestoresDraftWithoutReplayingSubmission() {
        val drafts = ComposerDrafts()
        drafts.replace("a", ComposerDrafts.Content("保留草稿"))
        drafts.begin("a", "editor-a")
        val restored = ComposerDrafts(drafts.checkpoint())
        assertEquals("保留草稿", restored.begin("a", "new-editor-a").draft.content.text)
    }

    @Test
    fun utf16ReferenceMovesOnInsertAndIsRemovedWhenEdited() {
        val drafts = ComposerDrafts()
        drafts.replace("a", ComposerDrafts.Content("😀 $"))
        val data =
            JSONObject()
                .put("mentionType", "skill")
                .put("name", "skill")
                .put("path", "/skill")
                .put("displayName", "技能")
        drafts.insert("a", 3, 4, data)
        drafts.edit("a", "你好😀 技能 ", 0, 0, 2)
        assertEquals(5, drafts.read("a").content.mentions.single().start)
        drafts.edit("a", "你好😀 技 ", 6, 1, 0)
        assertTrue(drafts.read("a").content.mentions.isEmpty())
    }
}
