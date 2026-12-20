package com.ririv.infinity.androidprivilege

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import com.ririv.infinity.virtualdisplay.AndroidDisplayCommands
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidInputProtocol
import java.util.concurrent.TimeUnit

/** Shizuku/Sui 的特权服务：副屏输入全部交给同一个输入引擎；shell 仅供用户选定此权限来源后的 Agent 工具使用。 */
class DisplayUserService @JvmOverloads constructor(private val context: Context,
    private val ownerUid: Int = context.applicationInfo.uid,
) : IDisplayPrivilegeService.Stub() {
    private val displays = OwnedAndroidDisplay(ownerUid)
    private val guidanceTasks by lazy { DisplayActivityTasks() }

    private fun requireCaller() = check(Binder.getCallingUid() == ownerUid) { "拒绝其它应用使用副屏特权通道" }

    override fun getUid(): Int { requireCaller(); return Process.myUid() }

    override fun createDisplay(surface: android.view.Surface, width: Int, height: Int, density: Int,
        refreshRate: Float, owner: IBinder,
    ): IDisplayOutput {
        requireCaller()
        require(width > 0 && height > 0 && density > 0 && refreshRate.isFinite() && refreshRate > 0)
        val identity = Binder.clearCallingIdentity()
        return try { TrustedDisplayOutput(context, ownerUid, surface, width, height, density, refreshRate, owner, ::requireCaller) }
        finally { Binder.restoreCallingIdentity(identity) }
    }

    override fun launch(displayId: Int, component: String) {
        requireCaller()
        val token = Binder.clearCallingIdentity()
        val info = try { displays.info(displayId) } finally { Binder.restoreCallingIdentity(token) }
        val process = ProcessBuilder(listOf("/system/bin/am") + AndroidDisplayCommands.launchArguments(info, component))
            .redirectErrorStream(true).start()
        process.outputStream.close()
        try {
            check(process.waitFor(15, TimeUnit.SECONDS)) { "Android App 启动超时" }
            val bytes = java.io.ByteArrayOutputStream().use { output ->
                val buffer = ByteArray(4096)
                while (true) {
                    val size = process.inputStream.read(buffer)
                    if (size < 0) break
                    check(output.size() + size <= 32768) { "Android App 启动输出超限" }
                    output.write(buffer, 0, size)
                }
                output.toByteArray()
            }
            AndroidDisplayCommands.requireSuccess(process.exitValue(), bytes.toString(Charsets.UTF_8), "", 0)
        } finally { process.destroy(); process.inputStream.close() }
        val identity = Binder.clearCallingIdentity()
        try {
            val tasks = DisplayActivityTasks()
            val packageName = requireNotNull(android.content.ComponentName.unflattenFromString(component)).packageName
            val verification = DisplayLaunchVerification(displayId, packageName)
            val deadline = SystemClock.uptimeMillis() + 5000
            var moved = false
            do {
                displays.info(displayId)
                val observed = tasks.list()
                if (verification.observe(observed, SystemClock.uptimeMillis())) return
                val matching = observed.filter { packageName in it.packages }
                // 单任务应用可能复用主屏已有任务；只迁移唯一匹配对象，不猜测多个任务的归属。
                if (!moved && matching.size == 1 && matching.single().displayId != displayId) {
                    tasks.move(matching.single(), displayId)
                    moved = true
                }
                Thread.sleep(100)
            } while (SystemClock.uptimeMillis() < deadline)
            error("应用未能稳定显示在 Android 副屏，系统或应用可能将任务移到了其它显示器；不能按启动命令返回值判定成功")
        } finally { Binder.restoreCallingIdentity(identity) }
    }

    override fun openInput(displayId: Int, width: Int, height: Int, owner: IBinder): IDisplayInputSession {
        requireCaller()
        val token = Binder.clearCallingIdentity()
        val engine = try {
            DisplayInputEngine(DisplayInputInjector(ownerUid, AndroidDisplayInfo(displayId, width, height)), SystemClock::uptimeMillis)
        } finally { Binder.restoreCallingIdentity(token) }
        return inputSession(engine, owner)
    }

    override fun capturePrimaryScreen(): android.os.Bundle {
        requireCaller()
        val token = Binder.clearCallingIdentity()
        return try {
            check(!context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) { "手机处于锁屏状态，不能读取主屏" }
            PrimaryScreen.capture()
        } finally { Binder.restoreCallingIdentity(token) }
    }

    override fun primaryGuidanceTarget(): android.os.Bundle? {
        requireCaller()
        val token = Binder.clearCallingIdentity()
        return try {
            if (context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return null
            val task = guidanceTasks.primaryGuidanceTask() ?: return null
            android.os.Bundle().apply {
                putInt("taskId", task.id)
                putString("component", task.topComponent)
            }
        } finally { Binder.restoreCallingIdentity(token) }
    }

    override fun openPrimaryInput(width: Int, height: Int, rotation: Int, owner: IBinder): IDisplayInputSession {
        requireCaller()
        val token = Binder.clearCallingIdentity()
        val engine = try {
            check(!context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) { "手机处于锁屏状态，不能操作主屏" }
            DisplayInputEngine(DisplayInputInjector.primary(PrimaryScreenGeometry(width, height, rotation)), SystemClock::uptimeMillis)
        } finally { Binder.restoreCallingIdentity(token) }
        return inputSession(engine, owner)
    }

    private fun inputSession(engine: DisplayInputEngine, owner: IBinder): IDisplayInputSession {
        val death = IBinder.DeathRecipient { engine.close() }
        try { owner.linkToDeath(death, 0) } catch (error: Exception) { engine.close(); throw error }
        return object : IDisplayInputSession.Stub() {
            override fun exchange(request: ByteArray): ByteArray {
                requireCaller()
                val decoded = AndroidInputProtocol.decodeRequest(request)
                val identity = Binder.clearCallingIdentity()
                return try { AndroidInputProtocol.encode(engine.exchange(decoded)) }
                finally { Binder.restoreCallingIdentity(identity) }
            }
            override fun close() {
                requireCaller()
                owner.unlinkToDeath(death, 0)
                val identity = Binder.clearCallingIdentity()
                try { engine.close() } finally { Binder.restoreCallingIdentity(identity) }
            }
        }
    }

    override fun startCommand(argv: Array<String>, cwd: String, owner: IBinder): IPrivilegedCommand {
        requireCaller()
        val identity = Binder.clearCallingIdentity()
        return try { PrivilegedCommandLease.start(argv, cwd, owner, ::requireCaller) }
        finally { Binder.restoreCallingIdentity(identity) }
    }

    override fun destroy() {
        check(Binder.getCallingUid() == ownerUid || Binder.getCallingUid() in setOf(0, 2000))
        Process.killProcess(Process.myPid())
    }
}
