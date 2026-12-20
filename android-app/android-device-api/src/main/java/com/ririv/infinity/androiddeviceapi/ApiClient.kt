package com.ririv.infinity.androiddeviceapi

import android.content.Context
import android.content.Intent
import android.net.LocalServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ApiClient(
    private val context: Context,
) {
    fun call(intent: Intent, stdin: String? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        val outputSocketName = "infinity-device-api-output-${UUID.randomUUID()}"
        val inputSocketName = stdin?.let { "infinity-device-api-input-${UUID.randomUUID()}" }

        val result = AtomicReference("")
        val failure = AtomicReference<Throwable?>(null)
        val outputDone = CountDownLatch(1)
        val inputDone = CountDownLatch(if (stdin == null) 0 else 1)

        LocalServerSocket(outputSocketName).use { outputServer ->
            val outputThread = Thread {
                runCatching {
                    outputServer.accept().use { socket ->
                        socket.inputStream.bufferedReader().use { reader ->
                            result.set(reader.readText())
                        }
                    }
                }.onFailure(failure::set)
                outputDone.countDown()
            }
            outputThread.start()

            val inputServer = inputSocketName?.let(::LocalServerSocket)
            val inputThread = if (inputServer != null) {
                Thread {
                    runCatching {
                        inputServer.accept().use { socket ->
                            socket.outputStream.bufferedWriter().use { writer ->
                                writer.write(stdin.orEmpty())
                                writer.flush()
                            }
                        }
                    }.onFailure(failure::set)
                    inputDone.countDown()
                    inputServer.close()
                }.also(Thread::start)
            } else {
                null
            }

            val requestIntent = Intent(intent).apply {
                putExtra(ApiContract.EXTRA_SOCKET_OUTPUT, outputSocketName)
                if (inputSocketName != null) {
                    putExtra(ApiContract.EXTRA_SOCKET_INPUT, inputSocketName)
                }
                setPackage(context.packageName)
            }
            context.sendBroadcast(requestIntent, PERMISSION_ANDROID_DEVICE_API)

            if (!outputDone.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                throw IllegalStateException("Timed out waiting for android-device-api output")
            }
            if (stdin != null && !inputDone.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                throw IllegalStateException("Timed out waiting for android-device-api input consumption")
            }

            inputThread?.join(100)
            outputThread.join(100)
        }

        failure.get()?.let { throw IllegalStateException("android-device-api call failed", it) }
        return result.get()
    }

    fun batteryStatus(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.batteryStatus(context), timeoutMs = timeoutMs)
    }

    fun audioInfo(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.audioInfo(context), timeoutMs = timeoutMs)
    }

    fun brightness(value: Int? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.brightness(context, value), timeoutMs = timeoutMs)
    }

    fun callLog(limit: Int = 20, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.callLog(context, limit), timeoutMs = timeoutMs)
    }

    fun cameraInfo(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.cameraInfo(context), timeoutMs = timeoutMs)
    }

    fun dialogConfirm(
        title: String,
        content: String,
        positive: String = "OK",
        negative: String = "Cancel",
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.dialogConfirm(context, title, content, positive, negative), timeoutMs = timeoutMs)
    }

    fun dialogText(
        title: String,
        hint: String? = null,
        value: String? = null,
        positive: String = "OK",
        negative: String = "Cancel",
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(
            ApiIntents.dialogText(context, title, hint, value, positive, negative),
            timeoutMs = timeoutMs,
        )
    }

    fun location(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.location(context), timeoutMs = timeoutMs)
    }

    fun contactList(query: String? = null, limit: Int = 100, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.contactList(context, query, limit), timeoutMs = timeoutMs)
    }

    fun download(
        url: String,
        titleHint: String? = null,
        description: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.download(context, url, titleHint, description), timeoutMs = timeoutMs)
    }

    fun filePick(
        mimeType: String = "*/*",
        allowMultiple: Boolean = false,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.filePick(context, mimeType, allowMultiple), timeoutMs = timeoutMs)
    }

    fun fingerprint(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.fingerprint(context), timeoutMs = timeoutMs)
    }

    fun infraredFrequencies(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.infraredFrequencies(context), timeoutMs = timeoutMs)
    }

    fun infraredTransmit(frequency: Int, pattern: IntArray, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.infraredTransmit(context, frequency, pattern), timeoutMs = timeoutMs)
    }

    fun keystore(
        action: String = ApiContract.ACTION_LIST,
        alias: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.keystore(context, action, alias), timeoutMs = timeoutMs)
    }

    fun jobScheduler(action: String = ApiContract.ACTION_LIST, id: Int? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.jobScheduler(context, action, id), timeoutMs = timeoutMs)
    }

    fun clipboardRead(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.clipboardRead(context), timeoutMs = timeoutMs)
    }

    fun clipboardWrite(text: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
        call(ApiIntents.clipboardWrite(context, text), timeoutMs = timeoutMs)
    }

    fun toast(text: String, short: Boolean = false, gravity: String = ApiContract.GRAVITY_MIDDLE) {
        call(ApiIntents.toast(context, text, short, gravity))
    }

    fun notification(
        title: String,
        content: String,
        channelId: String = "infinity-agent",
        channelName: String = "Eyo Agent",
        notificationId: Int = 1001,
    ): String {
        return call(
            ApiIntents.notification(
                context = context,
                title = title,
                content = content,
                channelId = channelId,
                channelName = channelName,
                notificationId = notificationId,
            ),
        )
    }

    fun permissionCheck(vararg permissions: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.permissionCheck(context, *permissions), timeoutMs = timeoutMs)
    }

    fun permissionRequest(vararg permissions: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.permissionRequest(context, *permissions), timeoutMs = timeoutMs)
    }

    fun mediaScan(vararg paths: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.mediaScan(context, *paths), timeoutMs = timeoutMs)
    }

    fun mediaPlayer(
        action: String = ApiContract.ACTION_INFO,
        uri: String? = null,
        url: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.mediaPlayer(context, action, uri, url), timeoutMs = timeoutMs)
    }

    fun microphoneRecord(action: String = ApiContract.ACTION_INFO, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.microphoneRecord(context, action), timeoutMs = timeoutMs)
    }

    fun nfc(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.nfc(context), timeoutMs = timeoutMs)
    }

    fun photoCapture(front: Boolean = false, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.photoCapture(context, front), timeoutMs = timeoutMs)
    }

    fun sensor(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.sensor(context), timeoutMs = timeoutMs)
    }

    fun safCreate(uri: String, name: String, mimeType: String = "application/octet-stream", timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safCreate(context, uri, name, mimeType), timeoutMs = timeoutMs)
    }

    fun safDirs(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safDirs(context), timeoutMs = timeoutMs)
    }

    fun safLs(uri: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safLs(context, uri), timeoutMs = timeoutMs)
    }

    fun safManageDir(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safManageDir(context), timeoutMs = timeoutMs)
    }

    fun safMkdir(uri: String, name: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safMkdir(context, uri, name), timeoutMs = timeoutMs)
    }

    fun safRead(uri: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safRead(context, uri), timeoutMs = timeoutMs)
    }

    fun safRm(uri: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safRm(context, uri), timeoutMs = timeoutMs)
    }

    fun safStat(uri: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safStat(context, uri), timeoutMs = timeoutMs)
    }

    fun safWrite(uri: String, text: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.safWrite(context, uri, text), timeoutMs = timeoutMs)
    }

    fun share(
        text: String? = null,
        uri: String? = null,
        type: String? = null,
        subject: String? = null,
        chooserTitle: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.share(context, text, uri, type, subject, chooserTitle), timeoutMs = timeoutMs)
    }

    fun smsInbox(limit: Int = 20, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.smsInbox(context, limit), timeoutMs = timeoutMs)
    }

    fun smsList(limit: Int = 20, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.smsList(context, limit), timeoutMs = timeoutMs)
    }

    fun smsSend(number: String, body: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.smsSend(context, number, body), timeoutMs = timeoutMs)
    }

    fun storageGet(mimeType: String = "*/*", timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.storageGet(context, mimeType), timeoutMs = timeoutMs)
    }

    fun speechToText(
        prompt: String? = null,
        language: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.speechToText(context, prompt, language), timeoutMs = timeoutMs)
    }

    fun telephonyCall(number: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.telephonyCall(context, number), timeoutMs = timeoutMs)
    }

    fun telephonyCellInfo(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.telephonyCellInfo(context), timeoutMs = timeoutMs)
    }

    fun telephonyDeviceInfo(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.telephonyDeviceInfo(context), timeoutMs = timeoutMs)
    }

    fun textToSpeech(
        text: String,
        language: String? = null,
        pitch: Float = 1.0f,
        rate: Float = 1.0f,
        engine: String? = null,
        queueMode: String = ApiContract.QUEUE_MODE_FLUSH,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(
            ApiIntents.textToSpeech(context, text, language, pitch, rate, engine, queueMode),
            timeoutMs = timeoutMs,
        )
    }

    fun vibrate(
        durationMs: Long = 300L,
        amplitude: Int? = null,
        pattern: LongArray? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.vibrate(context, durationMs, amplitude, pattern), timeoutMs = timeoutMs)
    }

    fun videoCapture(
        front: Boolean = false,
        maxDurationMs: Long? = null,
        quality: Int? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.videoCapture(context, front, maxDurationMs, quality), timeoutMs = timeoutMs)
    }

    fun torch(enable: Boolean = true, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.torch(context, enable), timeoutMs = timeoutMs)
    }

    fun usb(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.usb(context), timeoutMs = timeoutMs)
    }

    fun volume(
        stream: String = ApiContract.STREAM_MUSIC,
        volume: Int? = null,
        showUi: Boolean = false,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        return call(ApiIntents.volume(context, stream, volume, showUi), timeoutMs = timeoutMs)
    }

    fun wifiConnectionInfo(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.wifiConnectionInfo(context), timeoutMs = timeoutMs)
    }

    fun wifiEnable(enable: Boolean, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.wifiEnable(context, enable), timeoutMs = timeoutMs)
    }

    fun wifiScanInfo(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.wifiScanInfo(context), timeoutMs = timeoutMs)
    }

    fun wallpaper(uri: String? = null, path: String? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String {
        return call(ApiIntents.wallpaper(context, uri, path), timeoutMs = timeoutMs)
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
        const val PERMISSION_ANDROID_DEVICE_API = "com.ririv.infinity.permission.ANDROID_DEVICE_API"
    }
}
