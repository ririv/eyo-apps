package com.ririv.infinity.webui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Routes each attachment source to a system-owned activity. */
internal class AndroidComposerAttachments(context: Context) {
    private val context = context.applicationContext
    private val files = AndroidComposerAttachmentFiles(this.context)

    enum class Source(val wire: String) { PHOTOS("photos"), CAPTURE("capture"), FILE("file") }

    class Launchers(
        val photos: () -> Unit,
        val capture: (Uri) -> Unit,
        val documents: () -> Unit,
    )

    private sealed interface Request {
        object Photos : Request
        data class Capture(val file: File) : Request
        object Documents : Request
    }

    private sealed interface State {
        object Idle : State
        data class Waiting(val request: Request, val result: CompletableDeferred<List<Uri>>) : State
        data class Abandoned(val request: Request) : State
    }

    private var state: State = State.Idle
    var launchers: Launchers? = null

    suspend fun rpc(params: JSONObject?, id: Any?): String {
        if (id == null) return ""
        val source = Source.entries.firstOrNull { it.wire == params?.optString("source") }
            ?: return createErrorResponse(id, -32602, "Invalid composer attachment source")
        return try {
            createResponse(id, pick(source))
        } catch (error: ActivityNotFoundException) {
            if (source == Source.CAPTURE) createResponse(id, status("cameraUnavailable"))
            else createErrorResponse(id, -32000, "System attachment picker unavailable")
        } catch (error: AndroidComposerAttachmentFiles.UnreadableReference) {
            createResponse(id, status("fileReferenceUnavailable"))
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            createErrorResponse(id, -32000, "Could not pick attachment")
        }
    }

    private suspend fun pick(source: Source): JSONObject = withSelection(source) { selection, request ->
        if (selection.isEmpty()) status("cancelled")
        else {
            if (request === Request.Photos) require(selection.size <= MAX_PHOTOS)
            val attachments = JSONArray()
            for (uri in selection) {
                attachments.put(if (request === Request.Documents) files.reference(uri) else files.image(uri))
            }
            status("picked").put("attachments", attachments)
        }
    }

    private suspend fun <T> withSelection(source: Source, consume: (List<Uri>, Request) -> T): T =
        withContext(Dispatchers.Main.immediate) {
        check(state === State.Idle) { "Attachment picker already pending" }
        val launch = checkNotNull(launchers) { "Attachment picker is not attached" }
        val request = when (source) {
            Source.PHOTOS -> Request.Photos
            Source.CAPTURE -> {
                val directory = File(context.cacheDir, "composer-camera")
                check(directory.isDirectory || directory.mkdirs()) { "Camera cache directory unavailable" }
                Request.Capture(File.createTempFile("image-", ".jpg", directory))
            }
            Source.FILE -> Request.Documents
        }
        val active = State.Waiting(request, CompletableDeferred())
        state = active
        try {
            when (request) {
                Request.Photos -> launch.photos()
                is Request.Capture -> launch.capture(cameraUri(request))
                Request.Documents -> launch.documents()
            }
        } catch (error: Exception) {
            state = State.Idle
            cleanup(request)
            throw error
        }
        try {
            val selection = active.result.await()
            withContext(Dispatchers.IO) { consume(selection, request) }
        } finally {
            val current = state
            if (current === active) state = State.Abandoned(request)
            else if (current !is State.Abandoned || current.request !== request) cleanup(request)
        }
    }

    fun photosSelected(uris: List<Uri>) = complete(Request.Photos, uris)
    fun documentsSelected(uris: List<Uri>) = complete(Request.Documents, uris)
    fun cameraFinished(success: Boolean) {
        val request = when (val current = state) {
            is State.Waiting -> current.request
            is State.Abandoned -> current.request
            State.Idle -> return
        }
        if (request is Request.Capture) complete(request, if (success) listOf(cameraUri(request)) else emptyList())
    }

    private fun complete(request: Request, uris: List<Uri>) {
        when (val current = state) {
            is State.Waiting -> if (request === current.request) {
                state = State.Idle
                current.result.complete(uris)
            }
            is State.Abandoned -> if (request === current.request) {
                state = State.Idle
                cleanup(request)
            }
            State.Idle -> Unit
        }
    }

    fun abandonPendingSelection() {
        val current = state as? State.Waiting ?: return
        // 页面已换，旧系统回调不能被下一次选择消费。
        state = State.Abandoned(current.request)
        current.result.cancel()
    }

    private fun cameraUri(request: Request.Capture) =
        FileProvider.getUriForFile(context, "${context.packageName}.composer.camera", request.file)

    private fun cleanup(request: Request) {
        if (request is Request.Capture) request.file.delete()
    }

    private fun status(type: String): JSONObject = JSONObject().put("type", type)

    companion object {
        const val MAX_PHOTOS = 4
    }
}

@Composable
internal fun rememberAndroidComposerAttachments(): AndroidComposerAttachments {
    val context = LocalContext.current
    val picker = remember(context) { AndroidComposerAttachments(context) }
    val photos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AndroidComposerAttachments.MAX_PHOTOS), picker::photosSelected,
    )
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), picker::cameraFinished)
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), picker::documentsSelected)
    DisposableEffect(picker, photos, capture, documents) {
        picker.launchers = AndroidComposerAttachments.Launchers(
            photos = { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            capture = { uri -> capture.launch(uri) },
            documents = { documents.launch(arrayOf("*/*")) },
        )
        onDispose {
            picker.abandonPendingSelection()
            picker.launchers = null
        }
    }
    return picker
}
