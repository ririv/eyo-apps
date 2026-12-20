package com.ririv.infinity.androiddeviceapi

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

class TtsActivity : Activity(), TextToSpeech.OnInitListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var textToSpeech: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = intent.getStringExtra(ApiContract.EXTRA_ENGINE)
        textToSpeech = if (engine.isNullOrBlank()) {
            TextToSpeech(this, this)
        } else {
            TextToSpeech(this, this, engine)
        }
    }

    override fun onInit(status: Int) {
        val tts = textToSpeech ?: return finishWithError("TextToSpeech is unavailable")
        if (status != TextToSpeech.SUCCESS) {
            finishWithError("TextToSpeech initialization failed")
            return
        }

        val text = intent.getStringExtra(ApiContract.EXTRA_TEXT)
        if (text.isNullOrBlank()) {
            finishWithError("TextToSpeech text is required")
            return
        }

        intent.getStringExtra(ApiContract.EXTRA_LANGUAGE)?.let { tag ->
            val locale = Locale.forLanguageTag(tag)
            val result = tts.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                finishWithError("TextToSpeech language is not supported: $tag")
                return
            }
        }

        tts.setPitch(intent.getFloatExtra(ApiContract.EXTRA_PITCH, 1.0f))
        tts.setSpeechRate(intent.getFloatExtra(ApiContract.EXTRA_RATE, 1.0f))
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                mainHandler.post {
                    finishWithPayload(
                        JSONObject()
                            .put("code", 1)
                            .put("spoken", true)
                            .put("text", text)
                            .toString(),
                    )
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post { finishWithError("TextToSpeech speak failed") }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                mainHandler.post { finishWithError("TextToSpeech speak failed: $errorCode") }
            }
        })

        val queueMode = when (intent.getStringExtra(ApiContract.EXTRA_QUEUE_MODE)) {
            ApiContract.QUEUE_MODE_ADD -> TextToSpeech.QUEUE_ADD
            else -> TextToSpeech.QUEUE_FLUSH
        }
        val utteranceId = UUID.randomUUID().toString()
        val result = tts.speak(text, queueMode, null, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            finishWithError("TextToSpeech speak was rejected")
            return
        }
    }

    override fun onDestroy() {
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    private fun finishWithPayload(payload: String) {
        if (isFinishing) return
        ResultReturner.returnData(intent) { out -> out.print(payload) }
        finish()
    }

    private fun finishWithError(message: String) {
        if (isFinishing) return
        ResultReturner.returnData(intent) { out -> out.print(JSONObject().put("code", -1).put("error", message).toString()) }
        finish()
    }
}
