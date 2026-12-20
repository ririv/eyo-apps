package com.ririv.infinity.androiddeviceapi

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MediaActivity : Activity() {
    private var photoOutputFile: File? = null
    private var photoOutputUri: Uri? = null
    private var videoOutputFile: File? = null
    private var videoOutputUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent.getStringExtra(ApiContract.EXTRA_MEDIA_ACTION)) {
            ApiContract.MEDIA_ACTION_CAPTURE_PHOTO -> capturePhoto()
            ApiContract.MEDIA_ACTION_CAPTURE_VIDEO -> captureVideo()
            ApiContract.MEDIA_ACTION_PICK_FILE -> pickFile()
            ApiContract.MEDIA_ACTION_SPEECH_TO_TEXT -> speechToText()
            else -> finishWithError("Unsupported media action")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_CAPTURE_PHOTO -> handlePhotoResult(resultCode)
            REQUEST_CAPTURE_VIDEO -> handleVideoResult(resultCode, data)
            REQUEST_PICK_FILE -> handleFilePickResult(resultCode, data)
            REQUEST_SPEECH_TO_TEXT -> handleSpeechToTextResult(resultCode, data)
        }
    }

    private fun capturePhoto() {
        val targetFile = createPhotoOutputFile()
        val outputUri = FileProvider.getUriForFile(this, "${packageName}.androiddeviceapi.fileprovider", targetFile)
        photoOutputFile = targetFile
        photoOutputUri = outputUri

        val captureIntent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, outputUri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (intent.getBooleanExtra(ApiContract.EXTRA_FRONT, false)) {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                }
            }
        }

        grantUriPermissions(captureIntent, outputUri)
        runIntent(REQUEST_CAPTURE_PHOTO, captureIntent)
    }

    private fun captureVideo() {
        val targetFile = createVideoOutputFile()
        val outputUri = FileProvider.getUriForFile(this, "${packageName}.androiddeviceapi.fileprovider", targetFile)
        videoOutputFile = targetFile
        videoOutputUri = outputUri

        val captureIntent = Intent(android.provider.MediaStore.ACTION_VIDEO_CAPTURE).apply {
            putExtra(android.provider.MediaStore.EXTRA_OUTPUT, outputUri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (intent.hasExtra(ApiContract.EXTRA_MAX_DURATION_MS)) {
                val seconds = (intent.getLongExtra(ApiContract.EXTRA_MAX_DURATION_MS, 0L) / 1000L).toInt().coerceAtLeast(1)
                putExtra(android.provider.MediaStore.EXTRA_DURATION_LIMIT, seconds)
            }
            if (intent.hasExtra(ApiContract.EXTRA_QUALITY)) {
                putExtra(android.provider.MediaStore.EXTRA_VIDEO_QUALITY, intent.getIntExtra(ApiContract.EXTRA_QUALITY, 1))
            }
            if (intent.getBooleanExtra(ApiContract.EXTRA_FRONT, false)) {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                }
            }
        }

        grantUriPermissions(captureIntent, outputUri)
        runIntent(REQUEST_CAPTURE_VIDEO, captureIntent)
    }

    private fun pickFile() {
        val mimeType = intent.getStringExtra(ApiContract.EXTRA_MIME_TYPE).orEmpty().ifBlank { "*/*" }
        val pickIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, intent.getBooleanExtra(ApiContract.EXTRA_ALLOW_MULTIPLE, false))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runIntent(REQUEST_PICK_FILE, pickIntent)
    }

    private fun speechToText() {
        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            intent.getStringExtra(ApiContract.EXTRA_PROMPT)?.let {
                putExtra(RecognizerIntent.EXTRA_PROMPT, it)
            }
            intent.getStringExtra(ApiContract.EXTRA_LANGUAGE)?.let {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, it)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, it)
            }
        }
        runIntent(REQUEST_SPEECH_TO_TEXT, speechIntent)
    }

    private fun handlePhotoResult(resultCode: Int) {
        if (resultCode != RESULT_OK) {
            finishWithPayload(JSONObject().put("code", resultCode).put("cancelled", true).toString())
            return
        }

        val file = photoOutputFile ?: return finishWithError("Photo output file is missing")
        val uri = photoOutputUri ?: return finishWithError("Photo output uri is missing")
        val payload = JSONObject()
            .put("code", 1)
            .put("uri", uri.toString())
            .put("path", file.absolutePath)
            .put("mime_type", "image/jpeg")
            .put("size", file.length())
        finishWithPayload(payload.toString())
    }

    private fun handleVideoResult(resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) {
            finishWithPayload(JSONObject().put("code", resultCode).put("cancelled", true).toString())
            return
        }

        val file = videoOutputFile ?: return finishWithError("Video output file is missing")
        val uri = videoOutputUri ?: data?.data ?: return finishWithError("Video output uri is missing")
        val payload = buildUriPayload(uri)
        val mimeType = payload.optString("mime_type").ifBlank { "video/mp4" }
        payload
            .put("code", 1)
            .put("path", file.absolutePath)
            .put("size", file.length())
            .put("mime_type", mimeType)
            .put("duration_ms", readVideoDuration(uri))
        finishWithPayload(payload.toString())
    }

    private fun handleFilePickResult(resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null) {
            finishWithPayload(JSONObject().put("code", resultCode).put("cancelled", true).toString())
            return
        }

        val uris = mutableListOf<Uri>()
        data.data?.let(uris::add)
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                clip.getItemAt(index).uri?.let(uris::add)
            }
        }
        if (uris.isEmpty()) {
            finishWithError("No file was selected")
            return
        }

        uris.forEach { uri ->
            contentResolver.takePersistableUriPermissionSafely(data, uri)
        }

        val items = JSONArray()
        uris.distinct().forEach { uri -> items.put(buildUriPayload(uri)) }
        val payload = JSONObject()
            .put("code", 1)
            .put("count", items.length())
            .put("items", items)
        finishWithPayload(payload.toString())
    }

    private fun handleSpeechToTextResult(resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null) {
            finishWithPayload(JSONObject().put("code", resultCode).put("cancelled", true).toString())
            return
        }

        val results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
        val items = JSONArray()
        results.forEach(items::put)
        val payload = JSONObject()
            .put("code", 1)
            .put("text", results.firstOrNull().orEmpty())
            .put("results", items)
        finishWithPayload(payload.toString())
    }

    private fun buildUriPayload(uri: Uri): JSONObject {
        val payload = JSONObject()
            .put("uri", uri.toString())
            .put("mime_type", contentResolver.getType(uri))

        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) {
                    payload.put("display_name", cursor.getString(nameIndex))
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    payload.put("size", cursor.getLong(sizeIndex))
                }
            }
        }
        return payload
    }

    private fun grantUriPermissions(captureIntent: Intent, uri: Uri) {
        packageManager.queryIntentActivities(captureIntent, 0).forEach { resolved ->
            grantUriPermission(
                resolved.activityInfo.packageName,
                uri,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun createPhotoOutputFile(): File {
        val dir = File(cacheDir, "device-api/photos").apply { mkdirs() }
        return File.createTempFile("capture-", ".jpg", dir)
    }

    private fun createVideoOutputFile(): File {
        val dir = File(cacheDir, "device-api/videos").apply { mkdirs() }
        return File.createTempFile("capture-", ".mp4", dir)
    }

    private fun readVideoDuration(uri: Uri): Long {
        return contentResolver.query(uri, arrayOf(android.provider.MediaStore.Video.VideoColumns.DURATION), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use 0L
                val index = cursor.getColumnIndex(android.provider.MediaStore.Video.VideoColumns.DURATION)
                if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
            } ?: 0L
    }

    private fun runIntent(requestCode: Int, target: Intent) {
        try {
            startActivityForResult(target, requestCode)
        } catch (_: ActivityNotFoundException) {
            finishWithError("No activity can handle this request")
        }
    }

    private fun ContentResolver.takePersistableUriPermissionSafely(data: Intent, uri: Uri) {
        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        runCatching { takePersistableUriPermission(uri, flags) }
    }

    private fun finishWithPayload(payload: String) {
        ResultReturner.returnData(intent) { out -> out.print(payload) }
        finish()
    }

    private fun finishWithError(message: String) {
        ResultReturner.returnData(intent) { out ->
            out.print(JSONObject().put("code", -1).put("error", message).toString())
        }
        finish()
    }

    private companion object {
        const val REQUEST_CAPTURE_PHOTO = 1002
        const val REQUEST_CAPTURE_VIDEO = 1005
        const val REQUEST_PICK_FILE = 1003
        const val REQUEST_SPEECH_TO_TEXT = 1004
    }
}
