package com.ririv.infinity.displaypane

import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

enum class BrowserSiteMode { DESKTOP, MOBILE }

/** Keeps HTTP user-agent and supported client hints consistent for the selected site mode. */
internal class BrowserSiteIdentity(private val view: WebView) {
    private val mobileUserAgent = view.settings.userAgentString
    private val mobileMetadata = if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
        WebSettingsCompat.getUserAgentMetadata(view.settings)
    } else null

    fun apply(mode: BrowserSiteMode) {
        val desktop = mode == BrowserSiteMode.DESKTOP
        mobileMetadata?.let { original ->
            val metadata = if (!desktop) original else UserAgentMetadata.Builder(original)
                .setPlatform("Linux").setPlatformVersion("").setArchitecture("x86")
                .setBitness(64).setModel("").setMobile(false).setWow64(false)
                .setFormFactors(listOf("Desktop")).build()
            WebSettingsCompat.setUserAgentMetadata(view.settings, metadata)
        }
        view.settings.userAgentString = if (desktop) desktopBrowserUserAgent(mobileUserAgent) else mobileUserAgent
    }
}

private val androidUaPlatform = Regex("""\((?:Linux; )?Android [^)]*\)""")

internal fun desktopBrowserUserAgent(mobile: String): String =
    androidUaPlatform.replaceFirst(mobile, "(X11; Linux x86_64)").replace(" Mobile Safari/", " Safari/")
