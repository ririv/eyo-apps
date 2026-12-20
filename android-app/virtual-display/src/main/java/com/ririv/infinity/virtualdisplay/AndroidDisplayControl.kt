package com.ririv.infinity.virtualdisplay

data class AndroidDisplayInfo(val displayId: Int, val width: Int, val height: Int) {
    init {
        require(displayId > 0 && width > 0 && height > 0) { "必须使用已创建的副屏，不能操作主屏" }
    }
}

/** 内容坐标系的身份；只在显示器或真实内容尺寸变化时更新，不跟随预览位置和大小。 */
data class AndroidDisplayGeometry(val id: String, val info: AndroidDisplayInfo) {
    init { require(id.isNotBlank()) { "副屏几何标识不能为空" } }

    fun requireCurrent(expectedId: String) {
        if (id != expectedId) throw AndroidControlFailure(
            AndroidControlFailure.Reason.SCREENSHOT_REQUIRED, "副屏内容尺寸已变化，请重新截图后再操作",
        )
    }
}

data class AndroidDisplayPoint(val x: Float, val y: Float) {
    init { require(x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) { "坐标必须位于 0 到 1" } }
}

sealed interface AndroidDisplayInput {
    data class Tap(val point: AndroidDisplayPoint) : AndroidDisplayInput
    data class Swipe(val from: AndroidDisplayPoint, val to: AndroidDisplayPoint, val durationMs: Int) : AndroidDisplayInput {
        init { require(durationMs in 1..5000) { "手势时长必须位于 1 到 5000 毫秒" } }
    }
    data class Key(val keyCode: Int) : AndroidDisplayInput {
        init { require(keyCode in 0..400) { "Android 按键码无效" } }
    }
}

/** 所有命令显式携带副屏 ID；参数不参与 shell 语法。 */
object AndroidDisplayCommands {
    fun requireSuccess(exitCode: Int, stdout: String, stderr: String, omittedBytes: Long) {
        check(omittedBytes == 0L) { "Android 副屏命令输出超限，无法确认结果" }
        val output = (stderr + "\n" + stdout).trim()
        val failed = output.lineSequence().any {
            val line = it.trimStart()
            line.startsWith("Error") || line.startsWith("Exception") || line.contains("SecurityException")
        }
        check(exitCode == 0 && !failed) { output.ifBlank { "Android 副屏命令失败：$exitCode" } }
    }

    fun launchArguments(info: AndroidDisplayInfo, component: String): List<String> {
        require(component.matches(Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))) { "component 必须是 package/activity 格式" }
        // 新建的副屏任务由 Infinity 切换，不让手机桌面的最近任务把它提升到主屏。
        return listOf("start", "-W", "--display", info.displayId.toString(),
            "--activity-exclude-from-recents", "-n", component)
    }

}

interface AndroidDisplayControl {
    suspend fun geometry(): AndroidDisplayGeometry
    suspend fun launch(component: String)
    suspend fun input(input: AndroidDisplayInput, geometryId: String)
}

/** 启动和输入属于特权后端，不由显示 Pane 选择、授权或猜测权限来源。 */
interface AndroidDisplayBackend {
    suspend fun createDisplay(surface: android.view.Surface, width: Int, height: Int, density: Int, refreshRate: Float): AndroidDisplayOutput
    fun launch(info: AndroidDisplayInfo, component: String)
    fun openInput(info: AndroidDisplayInfo): AndroidInputSession
}
