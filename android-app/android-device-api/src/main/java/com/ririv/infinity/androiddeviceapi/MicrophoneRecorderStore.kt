package com.ririv.infinity.androiddeviceapi

import android.content.Context
import android.media.MediaRecorder
import org.json.JSONObject
import java.io.File

object MicrophoneRecorderStore {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    @Synchronized
    fun start(context: Context): JSONObject {
        stopInternal()
        val file = File(context.cacheDir, "device-api/audio").apply { mkdirs() }
            .let { dir -> File.createTempFile("record-", ".m4a", dir) }
        val mediaRecorder = MediaRecorder().apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }
        recorder = mediaRecorder
        outputFile = file
        return JSONObject().put("recording", true).put("path", file.absolutePath)
    }

    @Synchronized
    fun stop(): JSONObject {
        val file = outputFile
        stopInternal()
        return JSONObject()
            .put("recording", false)
            .put("path", file?.absolutePath)
            .put("size", file?.length() ?: 0)
    }

    @Synchronized
    fun info(): JSONObject {
        return JSONObject()
            .put("recording", recorder != null)
            .put("path", outputFile?.absolutePath)
            .put("size", outputFile?.length() ?: 0)
    }

    private fun stopInternal() {
        recorder?.runCatching {
            stop()
            reset()
            release()
        }
        recorder = null
        outputFile = null
    }
}
