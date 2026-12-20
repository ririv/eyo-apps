package com.ririv.infinity.phonecontrol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import com.ririv.infinity.virtualdisplay.AndroidControlFailure

class PhoneControlHistoryTest {
    private class Store : PhoneControlHistoryStore {
        val rows = mutableListOf<StoredPhoneControlHistoryEntry>()
        private var state = PhoneControlRecording(true, 0)
        private var nextId = 1L
        override fun recording() = state
        override fun setEnabled(enabled: Boolean) {
            if (state.enabled != enabled) state = PhoneControlRecording(enabled, state.generation + 1)
        }
        override fun clear() {
            state = state.copy(generation = state.generation + 1)
            rows.clear()
        }
        override fun append(entry: PhoneControlHistoryEntry, generation: Long) {
            if (state.enabled && generation == state.generation)
                rows.add(StoredPhoneControlHistoryEntry(nextId++, entry))
        }
        override fun list(beforeId: Long?, limit: Int) =
            rows.asReversed().filter { beforeId == null || it.id < beforeId }.take(limit)
    }

    private fun history(store: PhoneControlHistoryStore, onFailure: (Exception) -> Unit = { throw it }) =
        PhoneControlHistory(store, { 123L }, { code ->
            when (code) {
                3 -> "KEYCODE_HOME"
                4 -> "KEYCODE_BACK"
                else -> code.toString()
            }
        }, onFailure)

    @Test
    fun `读取控件树只记录操作名和结果`() = runTest {
        val history = history(Store())
        val response = JSONObject().put("success", true).put("contentItems", "可见控件正文")
        assertSame(response, history.recordPrimary { response }(call("a", "ui_tree")))
        assertSame(response, history.recordDisplay { response }(call("b", "ui_tree")))
        val entries = history.list(null).getJSONArray("entries")
        listOf("displayUiTree", "primaryUiTree").forEachIndexed { index, operation ->
            val entry = entries.getJSONObject(index)
            assertEquals(operation, entry.getString("operation"))
            assertEquals("succeeded", entry.getString("result"))
            assertFalse(entry.toString().contains("可见控件正文"))
        }
    }

    @Test
    fun `跨会话记录命令与结果但不保存输出或错误详情`() = runTest {
        val store = Store()
        val history = history(store)
        val response = JSONObject().put("success", true).put("contentItems", "截图")
        assertSame(response, history.recordPrimary { response }(call("a", "screenshot")))
        val command = "printf '%s' demo"
        val shell = history.beginShell("b", command)
        shell.finish(PhoneControlHistory.Result.Failed(PhoneControlHistory.Failure.COMMAND_FAILED))
        shell.finish(PhoneControlHistory.Result.Succeeded)
        val error = IllegalStateException("细节不能进入历史")
        assertSame(error, runCatching {
            history.recordDisplay { throw error }(call("b", "launch"))
        }.exceptionOrNull())
        assertTrue(runCatching {
            history.recordDisplay { throw CancellationException("中断") }(call("a", "touch"))
        }.exceptionOrNull() is CancellationException)

        val entries = history.list(null).getJSONArray("entries")
        assertEquals(4, entries.length())
        assertEquals("interrupted", entries.getJSONObject(0).getString("result"))
        assertEquals("failed", entries.getJSONObject(1).getString("result"))
        assertEquals("operationFailed", entries.getJSONObject(1).getString("failureReason"))
        assertEquals("b", entries.getJSONObject(2).getString("threadId"))
        assertEquals("commandFailed", entries.getJSONObject(2).getString("failureReason"))
        assertEquals(command, entries.getJSONObject(2).getJSONObject("detail").getString("command"))
        assertFalse(entries.toString().contains("输出正文"))
        assertFalse(entries.toString().contains("不得写入历史"))
        assertEquals("primaryScreenshot", entries.getJSONObject(3).getString("operation"))
        for (index in 0 until entries.length()) {
            val entry = entries.getJSONObject(index)
            val base = setOf("id", "threadId", "operation", "result", "timeMs")
            assertEquals(
                base + (if (entry.getString("result") == "failed") setOf("failureReason") else emptySet()) +
                    (if (index == 2) setOf("detail") else emptySet()),
                entry.keys().asSequence().toSet(),
            )
        }
    }

    @Test
    fun `记录点击长按滑动的相对坐标与具体按键`() = runTest {
        val store = Store()
        val history = history(store)
        val primary = history.recordPrimary { JSONObject().put("success", true) }
        val display = history.recordDisplay {
            throw AndroidControlFailure(AndroidControlFailure.Reason.SCREENSHOT_REQUIRED, "不可落盘")
        }
        primary(call("a", "touch").put("arguments", JSONObject("""{"action":"tap","x":0.1,"y":0.4}""")))
        primary(call("a", "touch").put("arguments", JSONObject("""{"action":"swipe","x":0.1,"y":0.4,"toX":0.1,"toY":0.4,"durationMs":600}""")))
        runCatching {
            display(call("b", "touch").put("arguments", JSONObject("""{"action":"swipe","x":0.1,"y":0.4,"toX":0.5,"toY":0.4,"durationMs":300}""")))
        }
        primary(call("a", "key").put("arguments", JSONObject("""{"keyCode":4}""")))
        primary(call("a", "key").put("arguments", JSONObject("""{"keyCode":3}""")))
        assertEquals(
            listOf("primaryTap", "primaryLongPress", "displaySwipe", "primaryBack", "primaryHome"),
            store.rows.map { it.entry.operation.wireName },
        )
        val entries = history.list(null).getJSONArray("entries")
        val result = entries.getJSONObject(2)
        assertEquals("screenshotRequired", result.getString("failureReason"))
        assertFalse(result.toString().contains("不可落盘"))
        assertEquals("KEYCODE_BACK", entries.getJSONObject(1).getJSONObject("detail").getString("name"))
        assertEquals(0.5, result.getJSONObject("detail").getJSONObject("to").getDouble("x"), 0.001)
        assertEquals(600, entries.getJSONObject(3).getJSONObject("detail").getInt("durationMs"))
        assertEquals(0.4, entries.getJSONObject(4).getJSONObject("detail").getJSONObject("point").getDouble("y"), 0.001)
    }

    @Test
    fun `记录写入失败不能改写已执行的结果`() = runTest {
        val writeError = IllegalStateException("写入失败")
        val store = object : PhoneControlHistoryStore by Store() {
            override fun append(entry: PhoneControlHistoryEntry, generation: Long) { throw writeError }
        }
        val failures = mutableListOf<Exception>()
        val history = history(store) { failures.add(it) }
        history.beginShell("a", "pwd").finish(PhoneControlHistory.Result.Succeeded)
        assertEquals(listOf(writeError), failures)
    }

    @Test
    fun `新记录插入后游标仍能无重复读取下一页`() = runTest {
        val store = Store()
        val item = PhoneControlHistoryEntry(
            "a", 123L, PhoneControlHistory.Operation.PRIMARY_KEY, PhoneControlHistory.Result.Succeeded,
        )
        repeat(54) { store.append(item, 0) }
        val history = history(store)
        val first = history.list(null)
        assertEquals(50, first.getJSONArray("entries").length())
        assertEquals(5L, first.getLong("nextCursor"))
        store.append(item, 0)
        val second = history.list(first.getLong("nextCursor"))
        val entries = second.getJSONArray("entries")
        assertEquals(listOf(4L, 3L, 2L, 1L), (0 until entries.length()).map { entries.getJSONObject(it).getLong("id") })
        assertTrue(second.isNull("nextCursor"))
    }

    @Test
    fun `关闭保留旧记录且清空不会让进行中的记录补回`() = runTest {
        val history = history(Store())
        val reply = JSONObject().put("success", true)
        val record = history.recordPrimary { reply }
        assertTrue(history.list(null).getBoolean("enabled"))
        record(call("old", "screenshot"))
        assertFalse(history.setEnabled(false).getBoolean("enabled"))
        assertSame(reply, record(call("disabled", "screenshot")))
        assertEquals(1, history.list(null).getJSONArray("entries").length())
        assertTrue(history.setEnabled(true).getBoolean("enabled"))
        history.recordPrimary {
            history.clear()
            reply
        }(call("in-flight", "screenshot"))
        assertEquals(0, history.list(null).getJSONArray("entries").length())
        record(call("new", "screenshot"))
        assertEquals("new", history.list(null).getJSONArray("entries").getJSONObject(0).getString("threadId"))
    }

    private fun call(thread: String, tool: String) = JSONObject()
        .put("threadId", thread).put("tool", tool)
        .put("arguments", JSONObject().put("private", "不得写入历史"))
}
