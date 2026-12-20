package com.ririv.infinity.androiddeviceapi

import android.content.BroadcastReceiver
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.LocalSocketAddress.Namespace
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintWriter
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

object ResultReturner {
    fun interface ResultWriter {
        fun write(output: PrintWriter)
    }

    abstract class WithInput : ResultWriter {
        protected lateinit var input: InputStream

        open fun attachInput(stream: InputStream) {
            input = stream
        }
    }

    abstract class WithStringInput : WithInput() {
        protected lateinit var inputText: String

        open fun trimInput(): Boolean = true

        final override fun attachInput(stream: InputStream) {
            super.attachInput(stream)
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                bytes.write(buffer, 0, read)
            }
            inputText = bytes.toString(StandardCharsets.UTF_8.name())
            if (trimInput()) {
                inputText = inputText.trim()
            }
        }
    }

    fun noteDone(receiver: BroadcastReceiver, intent: Intent) {
        returnData(receiver, intent, null)
    }

    fun copyIntentExtras(origIntent: Intent, newIntent: Intent) {
        newIntent.putExtra(ApiContract.EXTRA_API_METHOD, origIntent.getStringExtra(ApiContract.EXTRA_API_METHOD))
        newIntent.putExtra(ApiContract.EXTRA_SOCKET_OUTPUT, origIntent.getStringExtra(ApiContract.EXTRA_SOCKET_OUTPUT))
        newIntent.putExtra(ApiContract.EXTRA_SOCKET_INPUT, origIntent.getStringExtra(ApiContract.EXTRA_SOCKET_INPUT))
    }

    fun returnPlainText(caller: BroadcastReceiver, intent: Intent, text: String) {
        returnData(caller, intent) { out -> out.print(text) }
    }

    fun returnData(intent: Intent, writer: ResultWriter?) {
        thread(name = "android-device-api-activity") {
            runCatching {
                writeResult(intent = intent, writer = writer)
            }.onFailure {
                writeFailure(intent, it)
            }
        }
    }

    fun returnData(caller: BroadcastReceiver, intent: Intent, writer: ResultWriter?) {
        val pendingResult = caller.goAsync()
        thread(name = "android-device-api") {
            runCatching {
                writeResult(intent = intent, writer = writer)
            }.onFailure {
                writeFailure(intent, it)
            }
            pendingResult.finish()
        }
    }

    private fun writeResult(intent: Intent, writer: ResultWriter?) {
        val outputAddress = intent.getStringExtra(ApiContract.EXTRA_SOCKET_OUTPUT)
        if (outputAddress.isNullOrBlank()) {
            return
        }

        LocalSocket().use { outputSocket ->
            outputSocket.connect(outputAddress.toLocalSocketAddress())
            outputSocket.getOutputStream().bufferedWriter(StandardCharsets.UTF_8).use { outputWriter ->
                val printWriter = PrintWriter(outputWriter)
                if (writer is WithInput) {
                    val inputAddress = intent.getStringExtra(ApiContract.EXTRA_SOCKET_INPUT)
                    if (!inputAddress.isNullOrBlank()) {
                        LocalSocket().use { inputSocket ->
                            inputSocket.connect(inputAddress.toLocalSocketAddress())
                            writer.attachInput(inputSocket.inputStream)
                        }
                    }
                }
                writer?.write(printWriter)
                printWriter.flush()
            }
        }
    }

    private fun writeFailure(intent: Intent, throwable: Throwable) {
        val outputAddress = intent.getStringExtra(ApiContract.EXTRA_SOCKET_OUTPUT)
        if (outputAddress.isNullOrBlank()) {
            return
        }

        runCatching {
            LocalSocket().use { socket ->
                socket.connect(outputAddress.toLocalSocketAddress())
                socket.getOutputStream().bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                    writer.write("Api error: ${throwable.message ?: throwable::class.java.simpleName}\n")
                    writer.flush()
                }
            }
        }
    }

    private fun String.toLocalSocketAddress(): LocalSocketAddress {
        return if (startsWith("/")) {
            LocalSocketAddress(this, Namespace.FILESYSTEM)
        } else {
            LocalSocketAddress(this, Namespace.ABSTRACT)
        }
    }
}
