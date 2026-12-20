package com.ririv.infinity.androiddeviceapi

import android.content.Context
import android.content.Intent

object ApiIntents {
    fun create(context: Context, method: String): Intent {
        return Intent(ApiContract.ACTION_API).apply {
            setPackage(context.packageName)
            putExtra(ApiContract.EXTRA_API_METHOD, method)
        }
    }

    fun clipboardRead(context: Context): Intent = create(context, ApiContract.METHOD_CLIPBOARD)

    fun clipboardWrite(context: Context, text: String): Intent = create(context, ApiContract.METHOD_CLIPBOARD).apply {
        putExtra(ApiContract.EXTRA_TEXT, text)
    }

    fun audioInfo(context: Context): Intent = create(context, ApiContract.METHOD_AUDIO_INFO)

    fun batteryStatus(context: Context): Intent = create(context, ApiContract.METHOD_BATTERY_STATUS)

    fun brightness(context: Context, value: Int? = null): Intent = create(context, ApiContract.METHOD_BRIGHTNESS).apply {
        value?.let { putExtra(ApiContract.EXTRA_VALUE, it) }
    }

    fun callLog(context: Context, limit: Int = 20): Intent = create(context, ApiContract.METHOD_CALL_LOG).apply {
        putExtra(ApiContract.EXTRA_LIMIT, limit)
    }

    fun cameraInfo(context: Context): Intent = create(context, ApiContract.METHOD_CAMERA_INFO)

    fun dialogConfirm(
        context: Context,
        title: String,
        content: String,
        positive: String = "OK",
        negative: String = "Cancel",
    ): Intent = create(context, ApiContract.METHOD_DIALOG).apply {
        putExtra(ApiContract.EXTRA_INPUT_METHOD, ApiContract.DIALOG_CONFIRM)
        putExtra(ApiContract.EXTRA_TITLE, title)
        putExtra(ApiContract.EXTRA_CONTENT, content)
        putExtra(ApiContract.EXTRA_POSITIVE, positive)
        putExtra(ApiContract.EXTRA_NEGATIVE, negative)
    }

    fun dialogText(
        context: Context,
        title: String,
        hint: String? = null,
        value: String? = null,
        positive: String = "OK",
        negative: String = "Cancel",
    ): Intent = create(context, ApiContract.METHOD_DIALOG).apply {
        putExtra(ApiContract.EXTRA_INPUT_METHOD, ApiContract.DIALOG_TEXT)
        putExtra(ApiContract.EXTRA_TITLE, title)
        putExtra(ApiContract.EXTRA_HINT, hint)
        putExtra(ApiContract.EXTRA_VALUE, value)
        putExtra(ApiContract.EXTRA_POSITIVE, positive)
        putExtra(ApiContract.EXTRA_NEGATIVE, negative)
    }

    fun location(context: Context): Intent = create(context, ApiContract.METHOD_LOCATION)

    fun contactList(context: Context, query: String? = null, limit: Int = 100): Intent =
        create(context, ApiContract.METHOD_CONTACT_LIST).apply {
            putExtra(ApiContract.EXTRA_QUERY, query)
            putExtra(ApiContract.EXTRA_LIMIT, limit)
        }

    fun download(
        context: Context,
        url: String,
        titleHint: String? = null,
        description: String? = null,
    ): Intent = create(context, ApiContract.METHOD_DOWNLOAD).apply {
        putExtra(ApiContract.EXTRA_URL, url)
        putExtra(ApiContract.EXTRA_TITLE_HINT, titleHint)
        putExtra(ApiContract.EXTRA_DESCRIPTION, description)
    }

    fun filePick(
        context: Context,
        mimeType: String = "*/*",
        allowMultiple: Boolean = false,
    ): Intent = create(context, ApiContract.METHOD_FILE_PICK).apply {
        putExtra(ApiContract.EXTRA_MIME_TYPE, mimeType)
        putExtra(ApiContract.EXTRA_ALLOW_MULTIPLE, allowMultiple)
    }

    fun fingerprint(context: Context): Intent = create(context, ApiContract.METHOD_FINGERPRINT)

    fun infraredFrequencies(context: Context): Intent = create(context, ApiContract.METHOD_INFRARED_FREQUENCIES)

    fun infraredTransmit(context: Context, frequency: Int, pattern: IntArray): Intent =
        create(context, ApiContract.METHOD_INFRARED_TRANSMIT).apply {
            putExtra(ApiContract.EXTRA_FREQUENCY, frequency)
            putExtra(ApiContract.EXTRA_PATTERN, pattern)
        }

    fun keystore(context: Context, action: String = ApiContract.ACTION_LIST, alias: String? = null): Intent =
        create(context, ApiContract.METHOD_KEYSTORE).apply {
            putExtra(ApiContract.EXTRA_ACTION, action)
            putExtra(ApiContract.EXTRA_ALIAS, alias)
        }

    fun jobScheduler(context: Context, action: String = ApiContract.ACTION_LIST, id: Int? = null): Intent =
        create(context, ApiContract.METHOD_JOB_SCHEDULER).apply {
            putExtra(ApiContract.EXTRA_ACTION, action)
            id?.let { putExtra(ApiContract.EXTRA_VALUE, it) }
        }

    fun notification(
        context: Context,
        title: String,
        content: String,
        channelId: String = "infinity-agent",
        channelName: String = "Eyo Agent",
        notificationId: Int = 1001,
    ): Intent {
        return create(context, ApiContract.METHOD_NOTIFICATION).apply {
            putExtra(ApiContract.EXTRA_TITLE, title)
            putExtra(ApiContract.EXTRA_CONTENT, content)
            putExtra(ApiContract.EXTRA_CHANNEL_ID, channelId)
            putExtra(ApiContract.EXTRA_CHANNEL_NAME, channelName)
            putExtra(ApiContract.EXTRA_NOTIFICATION_ID, notificationId)
        }
    }

    fun permissionCheck(context: Context, vararg permissions: String): Intent {
        return create(context, ApiContract.METHOD_PERMISSION_CHECK).apply {
            putExtra(ApiContract.EXTRA_PERMISSIONS, permissions)
        }
    }

    fun permissionRequest(context: Context, vararg permissions: String): Intent {
        return create(context, ApiContract.METHOD_PERMISSION_REQUEST).apply {
            putExtra(ApiContract.EXTRA_PERMISSIONS, permissions)
        }
    }

    fun mediaScan(context: Context, vararg paths: String): Intent = create(context, ApiContract.METHOD_MEDIA_SCAN).apply {
        putExtra(ApiContract.EXTRA_FILES, paths)
        if (paths.size == 1) putExtra(ApiContract.EXTRA_PATH, paths.first())
    }

    fun mediaPlayer(
        context: Context,
        action: String = ApiContract.ACTION_INFO,
        uri: String? = null,
        url: String? = null,
    ): Intent = create(context, ApiContract.METHOD_MEDIA_PLAYER).apply {
        putExtra(ApiContract.EXTRA_ACTION, action)
        putExtra(ApiContract.EXTRA_URI, uri)
        putExtra(ApiContract.EXTRA_URL, url)
    }

    fun microphoneRecord(context: Context, action: String = ApiContract.ACTION_INFO): Intent =
        create(context, ApiContract.METHOD_MICROPHONE_RECORD).apply {
            putExtra(ApiContract.EXTRA_ACTION, action)
        }

    fun nfc(context: Context): Intent = create(context, ApiContract.METHOD_NFC)

    fun photoCapture(
        context: Context,
        front: Boolean = false,
    ): Intent = create(context, ApiContract.METHOD_PHOTO_CAPTURE).apply {
        putExtra(ApiContract.EXTRA_FRONT, front)
    }

    fun sensor(context: Context): Intent = create(context, ApiContract.METHOD_SENSOR)

    fun safCreate(context: Context, uri: String, name: String, mimeType: String = "application/octet-stream"): Intent =
        create(context, ApiContract.METHOD_SAF_CREATE).apply {
            putExtra(ApiContract.EXTRA_URI, uri)
            putExtra(ApiContract.EXTRA_NAME, name)
            putExtra(ApiContract.EXTRA_MIME_TYPE, mimeType)
        }

    fun safDirs(context: Context): Intent = create(context, ApiContract.METHOD_SAF_DIRS)

    fun safLs(context: Context, uri: String): Intent = create(context, ApiContract.METHOD_SAF_LS).apply {
        putExtra(ApiContract.EXTRA_URI, uri)
    }

    fun safManageDir(context: Context): Intent = create(context, ApiContract.METHOD_SAF_MANAGE_DIR)

    fun safMkdir(context: Context, uri: String, name: String): Intent = create(context, ApiContract.METHOD_SAF_MKDIR).apply {
        putExtra(ApiContract.EXTRA_URI, uri)
        putExtra(ApiContract.EXTRA_NAME, name)
    }

    fun safRead(context: Context, uri: String): Intent = create(context, ApiContract.METHOD_SAF_READ).apply {
        putExtra(ApiContract.EXTRA_URI, uri)
    }

    fun safRm(context: Context, uri: String): Intent = create(context, ApiContract.METHOD_SAF_RM).apply {
        putExtra(ApiContract.EXTRA_URI, uri)
    }

    fun safStat(context: Context, uri: String): Intent = create(context, ApiContract.METHOD_SAF_STAT).apply {
        putExtra(ApiContract.EXTRA_URI, uri)
    }

    fun safWrite(context: Context, uri: String, text: String): Intent = create(context, ApiContract.METHOD_SAF_WRITE).apply {
        putExtra(ApiContract.EXTRA_URI, uri)
        putExtra(ApiContract.EXTRA_TEXT, text)
    }

    fun share(
        context: Context,
        text: String? = null,
        uri: String? = null,
        type: String? = null,
        subject: String? = null,
        chooserTitle: String? = null,
    ): Intent = create(context, ApiContract.METHOD_SHARE).apply {
        putExtra(ApiContract.EXTRA_TEXT, text)
        putExtra(ApiContract.EXTRA_URI, uri)
        putExtra(ApiContract.EXTRA_TYPE, type)
        putExtra(ApiContract.EXTRA_SUBJECT, subject)
        putExtra(ApiContract.EXTRA_CHOOSER_TITLE, chooserTitle)
    }

    fun smsInbox(context: Context, limit: Int = 20): Intent = create(context, ApiContract.METHOD_SMS_INBOX).apply {
        putExtra(ApiContract.EXTRA_LIMIT, limit)
    }

    fun smsList(context: Context, limit: Int = 20): Intent = create(context, ApiContract.METHOD_SMS_LIST).apply {
        putExtra(ApiContract.EXTRA_LIMIT, limit)
    }

    fun smsSend(context: Context, number: String, body: String): Intent = create(context, ApiContract.METHOD_SMS_SEND).apply {
        putExtra(ApiContract.EXTRA_NUMBER, number)
        putExtra(ApiContract.EXTRA_BODY, body)
    }

    fun storageGet(context: Context, mimeType: String = "*/*"): Intent = create(context, ApiContract.METHOD_STORAGE_GET).apply {
        putExtra(ApiContract.EXTRA_MIME_TYPE, mimeType)
    }

    fun speechToText(
        context: Context,
        prompt: String? = null,
        language: String? = null,
    ): Intent = create(context, ApiContract.METHOD_SPEECH_TO_TEXT).apply {
        putExtra(ApiContract.EXTRA_PROMPT, prompt)
        putExtra(ApiContract.EXTRA_LANGUAGE, language)
    }

    fun telephonyCall(context: Context, number: String): Intent = create(context, ApiContract.METHOD_TELEPHONY_CALL).apply {
        putExtra(ApiContract.EXTRA_NUMBER, number)
    }

    fun telephonyCellInfo(context: Context): Intent = create(context, ApiContract.METHOD_TELEPHONY_CELL_INFO)

    fun telephonyDeviceInfo(context: Context): Intent = create(context, ApiContract.METHOD_TELEPHONY_DEVICE_INFO)

    fun textToSpeech(
        context: Context,
        text: String,
        language: String? = null,
        pitch: Float = 1.0f,
        rate: Float = 1.0f,
        engine: String? = null,
        queueMode: String = ApiContract.QUEUE_MODE_FLUSH,
    ): Intent = create(context, ApiContract.METHOD_TEXT_TO_SPEECH).apply {
        putExtra(ApiContract.EXTRA_TEXT, text)
        putExtra(ApiContract.EXTRA_LANGUAGE, language)
        putExtra(ApiContract.EXTRA_PITCH, pitch)
        putExtra(ApiContract.EXTRA_RATE, rate)
        putExtra(ApiContract.EXTRA_ENGINE, engine)
        putExtra(ApiContract.EXTRA_QUEUE_MODE, queueMode)
    }

    fun toast(
        context: Context,
        text: String,
        short: Boolean = false,
        gravity: String = ApiContract.GRAVITY_MIDDLE,
    ): Intent {
        return create(context, ApiContract.METHOD_TOAST).apply {
            putExtra(ApiContract.EXTRA_TEXT, text)
            putExtra(ApiContract.EXTRA_SHORT, short)
            putExtra(ApiContract.EXTRA_GRAVITY, gravity)
        }
    }

    fun torch(context: Context, enable: Boolean = true): Intent = create(context, ApiContract.METHOD_TORCH).apply {
        putExtra(ApiContract.EXTRA_ENABLE, enable)
    }

    fun usb(context: Context): Intent = create(context, ApiContract.METHOD_USB)

    fun videoCapture(
        context: Context,
        front: Boolean = false,
        maxDurationMs: Long? = null,
        quality: Int? = null,
    ): Intent = create(context, ApiContract.METHOD_VIDEO_CAPTURE).apply {
        putExtra(ApiContract.EXTRA_FRONT, front)
        maxDurationMs?.let { putExtra(ApiContract.EXTRA_MAX_DURATION_MS, it) }
        quality?.let { putExtra(ApiContract.EXTRA_QUALITY, it) }
    }

    fun vibrate(
        context: Context,
        durationMs: Long = 300L,
        amplitude: Int? = null,
        pattern: LongArray? = null,
    ): Intent = create(context, ApiContract.METHOD_VIBRATE).apply {
        putExtra(ApiContract.EXTRA_DURATION_MS, durationMs)
        amplitude?.let { putExtra(ApiContract.EXTRA_AMPLITUDE, it) }
        pattern?.let { putExtra(ApiContract.EXTRA_PATTERN, it) }
    }

    fun volume(
        context: Context,
        stream: String = ApiContract.STREAM_MUSIC,
        volume: Int? = null,
        showUi: Boolean = false,
    ): Intent = create(context, ApiContract.METHOD_VOLUME).apply {
        putExtra(ApiContract.EXTRA_STREAM, stream)
        volume?.let { putExtra(ApiContract.EXTRA_VOLUME, it) }
        putExtra(ApiContract.EXTRA_SHOW_UI, showUi)
    }

    fun wifiConnectionInfo(context: Context): Intent = create(context, ApiContract.METHOD_WIFI_CONNECTION_INFO)

    fun wifiEnable(context: Context, enable: Boolean): Intent = create(context, ApiContract.METHOD_WIFI_ENABLE).apply {
        putExtra(ApiContract.EXTRA_ENABLE, enable)
    }

    fun wifiScanInfo(context: Context): Intent = create(context, ApiContract.METHOD_WIFI_SCAN_INFO)

    fun wallpaper(context: Context, uri: String? = null, path: String? = null): Intent =
        create(context, ApiContract.METHOD_WALLPAPER).apply {
            putExtra(ApiContract.EXTRA_URI, uri)
            putExtra(ApiContract.EXTRA_PATH, path)
        }
}
