package com.ririv.infinity.webviewhost

/**
 * Web UI 如何响应系统返回键。由宿主显式选择，WebView 容器不猜测页面的导航模型。
 */
sealed interface WebUiBackNavigation {
    /** 不接管返回键，交给外层（例如外层浮层正盖在 Web UI 上）。 */
    data object Disabled : WebUiBackNavigation

    /** 沿 WebView 浏览历史后退，没有历史时交还系统。适合普通网页。 */
    data object History : WebUiBackNavigation

    /**
     * 由页面自己按层级处理返回。
     *
     * [script] 必须是同步表达式，求值为 true 表示页面已处理；其他结果（包括页面尚未
     * 加载完、入口不存在）都把这次返回交还系统。
     */
    data class Script(val script: String) : WebUiBackNavigation
}
