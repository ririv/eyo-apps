package com.ririv.infinity.androiddeviceapi

import com.ririv.infinity.androiddeviceapi.apis.AudioInfoApiHandler
import com.ririv.infinity.androiddeviceapi.apis.BatteryStatusApiHandler
import com.ririv.infinity.androiddeviceapi.apis.BrightnessApiHandler
import com.ririv.infinity.androiddeviceapi.apis.CallLogApiHandler
import com.ririv.infinity.androiddeviceapi.apis.CameraInfoApiHandler
import com.ririv.infinity.androiddeviceapi.apis.ClipboardApiHandler
import com.ririv.infinity.androiddeviceapi.apis.ContactListApiHandler
import com.ririv.infinity.androiddeviceapi.apis.DownloadApiHandler
import com.ririv.infinity.androiddeviceapi.apis.DialogApiHandler
import com.ririv.infinity.androiddeviceapi.apis.FilePickApiHandler
import com.ririv.infinity.androiddeviceapi.apis.FingerprintApiHandler
import com.ririv.infinity.androiddeviceapi.apis.InfraredFrequenciesApiHandler
import com.ririv.infinity.androiddeviceapi.apis.InfraredTransmitApiHandler
import com.ririv.infinity.androiddeviceapi.apis.JobSchedulerApiHandler
import com.ririv.infinity.androiddeviceapi.apis.LocationApiHandler
import com.ririv.infinity.androiddeviceapi.apis.KeystoreApiHandler
import com.ririv.infinity.androiddeviceapi.apis.MediaPlayerApiHandler
import com.ririv.infinity.androiddeviceapi.apis.MediaScanApiHandler
import com.ririv.infinity.androiddeviceapi.apis.MicrophoneRecordApiHandler
import com.ririv.infinity.androiddeviceapi.apis.NfcApiHandler
import com.ririv.infinity.androiddeviceapi.apis.NotificationApiHandler
import com.ririv.infinity.androiddeviceapi.apis.PhotoCaptureApiHandler
import com.ririv.infinity.androiddeviceapi.apis.PermissionCheckApiHandler
import com.ririv.infinity.androiddeviceapi.apis.PermissionRequestApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafCreateApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafDirsApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafLsApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafManageDirApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafMkdirApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafReadApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafRmApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafStatApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SafWriteApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SensorApiHandler
import com.ririv.infinity.androiddeviceapi.apis.ShareApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SmsInboxApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SmsListApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SmsSendApiHandler
import com.ririv.infinity.androiddeviceapi.apis.SpeechToTextApiHandler
import com.ririv.infinity.androiddeviceapi.apis.StorageGetApiHandler
import com.ririv.infinity.androiddeviceapi.apis.TelephonyCallApiHandler
import com.ririv.infinity.androiddeviceapi.apis.TelephonyCellInfoApiHandler
import com.ririv.infinity.androiddeviceapi.apis.TelephonyDeviceInfoApiHandler
import com.ririv.infinity.androiddeviceapi.apis.TextToSpeechApiHandler
import com.ririv.infinity.androiddeviceapi.apis.ToastApiHandler
import com.ririv.infinity.androiddeviceapi.apis.TorchApiHandler
import com.ririv.infinity.androiddeviceapi.apis.UsbApiHandler
import com.ririv.infinity.androiddeviceapi.apis.VideoCaptureApiHandler
import com.ririv.infinity.androiddeviceapi.apis.VibrateApiHandler
import com.ririv.infinity.androiddeviceapi.apis.VolumeApiHandler
import com.ririv.infinity.androiddeviceapi.apis.WallpaperApiHandler
import com.ririv.infinity.androiddeviceapi.apis.WifiConnectionInfoApiHandler
import com.ririv.infinity.androiddeviceapi.apis.WifiEnableApiHandler
import com.ririv.infinity.androiddeviceapi.apis.WifiScanInfoApiHandler

object ApiRegistry {
    private val handlers: Map<String, ApiHandler> = mapOf(
        ApiContract.METHOD_AUDIO_INFO to AudioInfoApiHandler,
        ApiContract.METHOD_BATTERY_STATUS to BatteryStatusApiHandler,
        ApiContract.METHOD_BRIGHTNESS to BrightnessApiHandler,
        ApiContract.METHOD_CALL_LOG to CallLogApiHandler,
        ApiContract.METHOD_CAMERA_INFO to CameraInfoApiHandler,
        ApiContract.METHOD_CLIPBOARD to ClipboardApiHandler,
        ApiContract.METHOD_CONTACT_LIST to ContactListApiHandler,
        ApiContract.METHOD_DOWNLOAD to DownloadApiHandler,
        ApiContract.METHOD_DIALOG to DialogApiHandler,
        ApiContract.METHOD_FILE_PICK to FilePickApiHandler,
        ApiContract.METHOD_FINGERPRINT to FingerprintApiHandler,
        ApiContract.METHOD_INFRARED_FREQUENCIES to InfraredFrequenciesApiHandler,
        ApiContract.METHOD_INFRARED_TRANSMIT to InfraredTransmitApiHandler,
        ApiContract.METHOD_JOB_SCHEDULER to JobSchedulerApiHandler,
        ApiContract.METHOD_KEYSTORE to KeystoreApiHandler,
        ApiContract.METHOD_LOCATION to LocationApiHandler,
        ApiContract.METHOD_MEDIA_PLAYER to MediaPlayerApiHandler,
        ApiContract.METHOD_MEDIA_SCAN to MediaScanApiHandler,
        ApiContract.METHOD_MICROPHONE_RECORD to MicrophoneRecordApiHandler,
        ApiContract.METHOD_NFC to NfcApiHandler,
        ApiContract.METHOD_NOTIFICATION to NotificationApiHandler,
        ApiContract.METHOD_PHOTO_CAPTURE to PhotoCaptureApiHandler,
        ApiContract.METHOD_PERMISSION_CHECK to PermissionCheckApiHandler,
        ApiContract.METHOD_PERMISSION_REQUEST to PermissionRequestApiHandler,
        ApiContract.METHOD_SAF_CREATE to SafCreateApiHandler,
        ApiContract.METHOD_SAF_DIRS to SafDirsApiHandler,
        ApiContract.METHOD_SAF_LS to SafLsApiHandler,
        ApiContract.METHOD_SAF_MANAGE_DIR to SafManageDirApiHandler,
        ApiContract.METHOD_SAF_MKDIR to SafMkdirApiHandler,
        ApiContract.METHOD_SAF_READ to SafReadApiHandler,
        ApiContract.METHOD_SAF_RM to SafRmApiHandler,
        ApiContract.METHOD_SAF_STAT to SafStatApiHandler,
        ApiContract.METHOD_SAF_WRITE to SafWriteApiHandler,
        ApiContract.METHOD_SENSOR to SensorApiHandler,
        ApiContract.METHOD_SHARE to ShareApiHandler,
        ApiContract.METHOD_SMS_INBOX to SmsInboxApiHandler,
        ApiContract.METHOD_SMS_LIST to SmsListApiHandler,
        ApiContract.METHOD_SMS_SEND to SmsSendApiHandler,
        ApiContract.METHOD_SPEECH_TO_TEXT to SpeechToTextApiHandler,
        ApiContract.METHOD_STORAGE_GET to StorageGetApiHandler,
        ApiContract.METHOD_TELEPHONY_CALL to TelephonyCallApiHandler,
        ApiContract.METHOD_TELEPHONY_CELL_INFO to TelephonyCellInfoApiHandler,
        ApiContract.METHOD_TELEPHONY_DEVICE_INFO to TelephonyDeviceInfoApiHandler,
        ApiContract.METHOD_TEXT_TO_SPEECH to TextToSpeechApiHandler,
        ApiContract.METHOD_TOAST to ToastApiHandler,
        ApiContract.METHOD_TORCH to TorchApiHandler,
        ApiContract.METHOD_USB to UsbApiHandler,
        ApiContract.METHOD_VIDEO_CAPTURE to VideoCaptureApiHandler,
        ApiContract.METHOD_VIBRATE to VibrateApiHandler,
        ApiContract.METHOD_VOLUME to VolumeApiHandler,
        ApiContract.METHOD_WALLPAPER to WallpaperApiHandler,
        ApiContract.METHOD_WIFI_CONNECTION_INFO to WifiConnectionInfoApiHandler,
        ApiContract.METHOD_WIFI_ENABLE to WifiEnableApiHandler,
        ApiContract.METHOD_WIFI_SCAN_INFO to WifiScanInfoApiHandler,
    )

    fun get(method: String): ApiHandler? = handlers[method]
}
