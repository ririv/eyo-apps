// 由 web-ui 的 MobilePlatformRpc 接口生成，请勿手改。
package com.ririv.infinity.webui

internal enum class SharedMobilePlatformRpc(val wireName: String) {
    OpenBrowser("i-platform/openBrowser"),
    OpenAuthorizationUrl("i-platform/openAuthorizationUrl"),
    PickDirectory("i-platform/pickDirectory"),
    FsList("i-platform/fsList"),
    PreviewOpen("i-platform/previewOpen"),
    PickComposerAttachments("i-platform/pickComposerAttachments"),
    DictionaryRequest("i-platform/dictionaryRequest"),
    DictionaryChooseLibrary("i-platform/dictionaryChooseLibrary");

    companion object {
        private val byWireName = entries.associateBy { it.wireName }
        fun fromWireName(method: String): SharedMobilePlatformRpc? = byWireName[method]
    }
}
