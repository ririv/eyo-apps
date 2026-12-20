package com.ririv.infinity.godotplayer

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class GodotPackPickerActivity : ComponentActivity() {
    private var selectedUri: Uri? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) finish() else stageAndPlay(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val previousSelection = savedInstanceState?.getString(SELECTED_URI)
        when {
            previousSelection != null -> stageAndPlay(Uri.parse(previousSelection))
            savedInstanceState == null -> picker.launch(arrayOf("*/*"))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        selectedUri?.let { outState.putString(SELECTED_URI, it.toString()) }
    }

    private fun stageAndPlay(uri: Uri) {
        selectedUri = uri
        val progress = ProgressBar(this).apply {
            contentDescription = getString(R.string.godot_pack_loading)
        }
        setContentView(FrameLayout(this).apply {
            addView(progress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        })

        lifecycleScope.launch {
            val pack = File(cacheDir, "godot-pack-${UUID.randomUUID()}.pck")
            try {
                withContext(Dispatchers.IO) { copyPack(uri, pack) }
                GodotPlayer.play(this@GodotPackPickerActivity, pack)
            } catch (error: Exception) {
                withContext(NonCancellable + Dispatchers.IO) { pack.delete() }
                when (error) {
                    is CancellationException -> throw error
                    is InvalidPack -> showError(R.string.godot_pack_invalid)
                    is IOException, is SecurityException -> {
                        Log.e(TAG, "无法读取 Godot 项目包", error)
                        showError(R.string.godot_pack_read_error)
                    }
                    else -> throw error
                }
                return@launch
            }
            finish()
        }
    }

    private suspend fun copyPack(uri: Uri, pack: File) {
        val context = currentCoroutineContext()
        val source = contentResolver.openInputStream(uri) ?: throw IOException("文件提供方未返回输入流")
        source.buffered().use { input ->
            val magic = "GDPC".encodeToByteArray()
            val header = ByteArray(magic.size)
            try {
                DataInputStream(input).readFully(header)
            } catch (_: EOFException) {
                throw InvalidPack()
            }
            if (!header.contentEquals(magic)) throw InvalidPack()

            pack.outputStream().buffered().use { output ->
                output.write(header)
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    private fun showError(message: Int) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private class InvalidPack : IOException()

    private companion object {
        const val SELECTED_URI = "selected_pack_uri"
        const val TAG = "GodotPackPicker"
    }
}
