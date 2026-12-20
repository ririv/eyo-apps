package com.ririv.infinity.phonecontrol

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import com.ririv.infinity.virtualdisplay.AndroidControlFailure
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 记录 Infinity 原生手机操控的选定输入和结果，不保留工具输出。 */
class PhoneControlHistory internal constructor(
    private val store: PhoneControlHistoryStore,
    private val now: () -> Long,
    private val keyName: (Int) -> String,
    private val onWriteFailure: (Exception) -> Unit,
) {
    constructor(context: Context) : this(
        SqlitePhoneControlHistory(context.applicationContext),
        System::currentTimeMillis,
        KeyEvent::keyCodeToString,
        { Log.e("PhoneControlHistory", "保存手机操控记录失败：${it.javaClass.simpleName}") },
    )

    enum class Operation(val wireName: String) {
        PRIMARY_SCREENSHOT("primaryScreenshot"), PRIMARY_UI_TREE("primaryUiTree"),
        PRIMARY_TOUCH("primaryTouch"), PRIMARY_KEY("primaryKey"),
        PRIMARY_TAP("primaryTap"), PRIMARY_LONG_PRESS("primaryLongPress"), PRIMARY_SWIPE("primarySwipe"),
        PRIMARY_BACK("primaryBack"), PRIMARY_HOME("primaryHome"),
        DISPLAY_OPEN("displayOpen"), DISPLAY_LAUNCH("displayLaunch"), DISPLAY_SCREENSHOT("displayScreenshot"),
        DISPLAY_UI_TREE("displayUiTree"),
        DISPLAY_TOUCH("displayTouch"), DISPLAY_KEY("displayKey"),
        DISPLAY_TAP("displayTap"), DISPLAY_LONG_PRESS("displayLongPress"), DISPLAY_SWIPE("displaySwipe"),
        DISPLAY_BACK("displayBack"), DISPLAY_HOME("displayHome"), SHELL("shell"),
    }

    enum class Failure(val wireName: String) {
        AUTHORIZATION_REQUIRED("authorizationRequired"), CONNECTION_UNAVAILABLE("connectionUnavailable"),
        SCREENSHOT_REQUIRED("screenshotRequired"), SCREENSHOT_UNAVAILABLE("screenshotUnavailable"),
        UNSUPPORTED("unsupported"), TIMEOUT("timeout"), COMMAND_FAILED("commandFailed"),
        SYSTEM_DENIED("systemDenied"), OPERATION_FAILED("operationFailed"),
    }

    sealed interface Result {
        data object Succeeded : Result
        data object Interrupted : Result
        data class Failed(val reason: Failure) : Result
    }

    fun recordPrimary(execute: suspend (JSONObject) -> JSONObject): suspend (JSONObject) -> JSONObject {
        val record = recorded({ captureScreenAction(it, HistoryScreen.Primary) }, execute = execute)
        // 标注是临时视觉提示，不是对目标应用执行的手机操作，也不落盘绘制内容。
        return { request ->
            when (request.getString("tool")) {
                "show_guidance", "clear_guidance" -> execute(request)
                else -> record(request)
            }
        }
    }

    fun recordDisplay(execute: suspend (JSONObject) -> JSONObject): suspend (JSONObject) -> JSONObject =
        recorded({ captureScreenAction(it, HistoryScreen.Display) }, execute = execute)

    /** Captures recording eligibility when a streamed command starts, not when it exits. */
    fun beginShell(threadId: String, command: String): ShellRecord {
        val generation = recordingGeneration()
        val detail = command.takeIf { it.isNotBlank() && it.length <= 65536 }?.let { PhoneControlHistoryDetail.Shell(it) }
        return ShellRecord { result ->
            if (generation != null) append(PhoneControlHistoryEntry(threadId, now(), Operation.SHELL, result, detail), generation)
        }
    }

    class ShellRecord internal constructor(private val complete: (Result) -> Unit) {
        private val completed = AtomicBoolean()
        fun finish(result: Result) {
            if (completed.compareAndSet(false, true)) complete(result)
        }
    }

    private fun recordingGeneration(): Long? = try {
        store.recording().let { if (it.enabled) it.generation else null }
    } catch (error: Exception) {
        onWriteFailure(error)
        null
    }

    private fun append(entry: PhoneControlHistoryEntry, generation: Long) {
        try {
            store.append(entry, generation)
        } catch (error: Exception) {
            // 记录失败不能让已发生的动作重试。
            onWriteFailure(error)
        }
    }

    private fun recorded(
        action: (JSONObject) -> HistoryAction,
        unsuccessful: Failure = Failure.OPERATION_FAILED,
        execute: suspend (JSONObject) -> JSONObject,
    ): suspend (JSONObject) -> JSONObject = record@{ request ->
        val generation = withContext(Dispatchers.IO) { recordingGeneration() }
        if (generation == null) return@record execute(request)
        var result: Result = Result.Failed(Failure.OPERATION_FAILED)
        try {
            execute(request).also {
                result = if (it.getBoolean("success")) Result.Succeeded else Result.Failed(unsuccessful)
            }
        } catch (error: CancellationException) {
            result = if (error is TimeoutCancellationException && currentCoroutineContext().isActive)
                Result.Failed(Failure.TIMEOUT) else Result.Interrupted
            throw error
        } catch (error: Exception) {
            result = Result.Failed(when (error) {
                is AndroidControlFailure -> when (error.reason) {
                    AndroidControlFailure.Reason.AUTHORIZATION_REQUIRED -> Failure.AUTHORIZATION_REQUIRED
                    AndroidControlFailure.Reason.CONNECTION_UNAVAILABLE -> Failure.CONNECTION_UNAVAILABLE
                    AndroidControlFailure.Reason.SCREENSHOT_REQUIRED -> Failure.SCREENSHOT_REQUIRED
                    AndroidControlFailure.Reason.SCREENSHOT_UNAVAILABLE -> Failure.SCREENSHOT_UNAVAILABLE
                    AndroidControlFailure.Reason.UNSUPPORTED -> Failure.UNSUPPORTED
                }
                is TimeoutException -> Failure.TIMEOUT
                is SecurityException -> Failure.SYSTEM_DENIED
                else -> Failure.OPERATION_FAILED
            })
            throw error
        } finally {
            val completedAt = now()
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    val recordedAction = action(request)
                    store.append(
                        PhoneControlHistoryEntry(
                            request.getString("threadId"), completedAt, recordedAction.operation, result, recordedAction.detail,
                        ),
                        generation,
                    )
                } catch (error: Exception) {
                    // 原生操作已经发生；记录写入失败不能把结果改成失败，诱使调用方重新执行。
                    onWriteFailure(error)
                }
            }
        }
    }

    suspend fun list(beforeId: Long?): JSONObject = withContext(Dispatchers.IO) { page(beforeId) }

    suspend fun setEnabled(enabled: Boolean): JSONObject = withContext(Dispatchers.IO) {
        store.setEnabled(enabled)
        page(null)
    }

    suspend fun clear(): JSONObject = withContext(Dispatchers.IO) {
        store.clear()
        page(null)
    }

    private fun page(beforeId: Long?): JSONObject {
        require(beforeId == null || beforeId > 0) { "手机操控记录游标无效" }
        val rows = store.list(beforeId, PAGE_SIZE + 1)
        val entries = rows.take(PAGE_SIZE)
        return JSONObject().put("enabled", store.recording().enabled).put("entries", JSONArray(entries.map { row ->
            JSONObject().put("id", row.id).put("threadId", row.entry.threadId)
                .put("timeMs", row.entry.timeMs).put("operation", row.entry.operation.wireName)
                .put("result", row.entry.result.wireName)
                .also { item ->
                    val result = row.entry.result
                    if (result is Result.Failed) item.put("failureReason", result.reason.wireName)
                    val detail = row.entry.detail
                    if (detail != null) item.put("detail", detail.toJson().apply {
                        if (detail is PhoneControlHistoryDetail.Key) put("name", keyName(detail.code))
                    })
                }
        })).put("nextCursor", if (rows.size > PAGE_SIZE) entries.last().id else JSONObject.NULL)
    }

    private companion object { const val PAGE_SIZE = 50 }
}

internal val PhoneControlHistory.Result.wireName: String
    get() = when (this) {
        PhoneControlHistory.Result.Succeeded -> "succeeded"
        PhoneControlHistory.Result.Interrupted -> "interrupted"
        is PhoneControlHistory.Result.Failed -> "failed"
    }

internal data class PhoneControlHistoryEntry(
    val threadId: String,
    val timeMs: Long,
    val operation: PhoneControlHistory.Operation,
    val result: PhoneControlHistory.Result,
    val detail: PhoneControlHistoryDetail? = null,
)
internal data class StoredPhoneControlHistoryEntry(val id: Long, val entry: PhoneControlHistoryEntry)

internal data class PhoneControlRecording(val enabled: Boolean, val generation: Long)

internal interface PhoneControlHistoryStore {
    fun recording(): PhoneControlRecording
    fun setEnabled(enabled: Boolean)
    fun clear()
    fun append(entry: PhoneControlHistoryEntry, generation: Long)
    fun list(beforeId: Long?, limit: Int): List<StoredPhoneControlHistoryEntry>
}
