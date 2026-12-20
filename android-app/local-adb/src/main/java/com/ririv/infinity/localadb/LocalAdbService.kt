package com.ririv.infinity.localadb

/** 服务种类由调用方明确指定，配对端口与连接端口不能混用。 */
enum class LocalAdbService(val type: String, val unavailableMessage: String) {
    CONNECTION("_adb-tls-connect._tcp", "尚未发现本机无线调试服务"),
    PAIRING("_adb-tls-pairing._tcp", "未发现本机配对服务，请在分屏中保持系统的配对码弹窗打开"),
    ;

    fun accepts(serviceType: String, serviceName: String): Boolean =
        serviceType.trimEnd('.').equals(type, ignoreCase = true) && when (this) {
            CONNECTION -> true
            // AOSP 的配对码实例使用 adb- 前缀；studio- 是另一种二维码流程。
            // https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/main/docs/dev/adb_wifi.md
            PAIRING -> serviceName.startsWith("adb-")
        }
}
