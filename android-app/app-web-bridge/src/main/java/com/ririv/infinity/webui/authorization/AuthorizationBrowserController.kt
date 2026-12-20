package com.ririv.infinity.webui.authorization

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import androidx.core.net.toUri
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

class AuthorizationBrowserController(
    context: Context,
    private val returnActivity: Class<out Activity>,
) {
    companion object {
        private const val TAG = "AuthorizationBrowser"
        private const val CUSTOM_TABS_SESSION_WAIT_MS = 750L
        private const val AUTHORIZATION_TAB_HEIGHT_PERCENT = 88
        private const val AUTHORIZATION_TAB_CORNER_RADIUS_DP = 16
    }

    private val appContext = context.applicationContext
    private val customTabsLock = Any()
    private var customTabsConnection: CustomTabsServiceConnection? = null
    private var customTabsSession: CustomTabsSession? = null

    fun open(url: String) {
        val customTabsPackage = CustomTabsClient.getPackageName(appContext, emptyList())
        if (customTabsPackage == null) {
            Log.w(TAG, "no custom tabs provider found; falling back to external browser ${summarizeUrl(url)}")
            openExternalUrl(url)
            return
        }

        val uri = Uri.parse(url)
        val session = createCustomTabsSession(customTabsPackage, uri)
        val partialHeightPx = authorizationTabHeightPx()
        val customTabsIntent = CustomTabsIntent.Builder(session)
            .setShowTitle(true)
            .setInitialActivityHeightPx(partialHeightPx, CustomTabsIntent.ACTIVITY_HEIGHT_FIXED)
            .setToolbarCornerRadiusDp(AUTHORIZATION_TAB_CORNER_RADIUS_DP)
            .setBackgroundInteractionEnabled(false)
            .build()
        customTabsIntent.intent.setPackage(customTabsPackage)
        customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        Log.i(
            TAG,
            "opening authorization url with partial custom tabs package=$customTabsPackage partialHeightPx=$partialHeightPx cornerRadiusDp=$AUTHORIZATION_TAB_CORNER_RADIUS_DP hasSession=${session != null} ${summarizeUrl(url)}"
        )
        try {
            customTabsIntent.launchUrl(appContext, uri)
            Log.d(TAG, "authorization url launch returned package=$customTabsPackage")
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    fun cancel() {
        Log.i(TAG, "authorization browser flow canceled")
        release()
    }

    fun onLoginCompleted(success: Boolean) {
        Log.i(TAG, "authorization browser flow completed success=$success")
        release()
        if (success) {
            bringAppToFront()
        }
    }

    fun onJsonRpcRequest(message: String) {
        val json = parseJson(message) ?: return
        if (json.optString("method") == "account/login/cancel") {
            cancel()
        }
    }

    fun onJsonRpcEvent(eventJson: String) {
        val json = parseJson(eventJson) ?: return
        if (json.optString("method") != "account/login/completed") {
            return
        }
        val success = json.optJSONObject("params")?.optBoolean("success") == true
        onLoginCompleted(success)
    }

    private fun createCustomTabsSession(packageName: String, uri: Uri): CustomTabsSession? {
        release()
        val latch = CountDownLatch(1)
        val sessionRef = AtomicReference<CustomTabsSession?>(null)
        val callback = object : CustomTabsCallback() {
            override fun onNavigationEvent(navigationEvent: Int, extras: Bundle?) {
                Log.d(
                    TAG,
                    "authorization custom tab navigation event=${navigationEventName(navigationEvent)} extras=${extras?.keySet()?.joinToString()}"
                )
            }
        }
        val connection = object : CustomTabsServiceConnection() {
            override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
                Log.d(TAG, "custom tabs service connected package=${name.packageName}")
                client.warmup(0)
                val session = client.newSession(callback)
                session?.mayLaunchUrl(uri, null, null)
                synchronized(customTabsLock) {
                    customTabsSession = session
                }
                sessionRef.set(session)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.d(TAG, "custom tabs service disconnected package=${name?.packageName}")
                synchronized(customTabsLock) {
                    customTabsConnection = null
                    customTabsSession = null
                }
            }
        }
        synchronized(customTabsLock) {
            customTabsConnection = connection
        }
        val bound = CustomTabsClient.bindCustomTabsService(appContext, packageName, connection)
        if (!bound) {
            Log.w(TAG, "failed to bind custom tabs service package=$packageName")
            release()
            return null
        }
        val connected = latch.await(CUSTOM_TABS_SESSION_WAIT_MS, TimeUnit.MILLISECONDS)
        if (!connected) {
            Log.w(TAG, "timed out waiting for custom tabs service package=$packageName")
        }
        return sessionRef.get()
    }

    private fun release() {
        val connection = synchronized(customTabsLock) {
            val current = customTabsConnection
            customTabsConnection = null
            customTabsSession = null
            current
        }
        if (connection != null) {
            try {
                appContext.unbindService(connection)
                Log.d(TAG, "custom tabs service unbound")
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "custom tabs service was not bound type=${e.javaClass.simpleName}")
            }
        }
    }

    private fun openExternalUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    private fun authorizationTabHeightPx(): Int {
        val height = appContext.resources.displayMetrics.heightPixels
        return height * AUTHORIZATION_TAB_HEIGHT_PERCENT / 100
    }

    private fun navigationEventName(event: Int): String {
        return when (event) {
            CustomTabsCallback.NAVIGATION_STARTED -> "started"
            CustomTabsCallback.NAVIGATION_FINISHED -> "finished"
            CustomTabsCallback.NAVIGATION_FAILED -> "failed"
            CustomTabsCallback.NAVIGATION_ABORTED -> "aborted"
            CustomTabsCallback.TAB_SHOWN -> "shown"
            CustomTabsCallback.TAB_HIDDEN -> "hidden"
            else -> "unknown($event)"
        }
    }

    private fun bringAppToFront() {
        // 和桌面图标共用主任务，登录回跳只把原有页面带到前台。
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setClass(appContext, returnActivity)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        Log.d(TAG, "bringing app to front after authorization")
        try {
            appContext.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "failed to bring app to front after authorization type=${e.javaClass.simpleName}")
        }
    }

    private fun summarizeUrl(url: String): String {
        val uri = try {
            url.toUri()
        } catch (_: Exception) {
            return "url=<invalid> length=${url.length}"
        }
        return "scheme=${uri.scheme} host=${uri.host} length=${url.length}"
    }

    private fun parseJson(value: String): JSONObject? {
        return try {
            JSONObject(value)
        } catch (_: Exception) {
            null
        }
    }
}
