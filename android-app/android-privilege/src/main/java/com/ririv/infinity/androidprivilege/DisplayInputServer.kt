package com.ririv.infinity.androidprivilege

import android.os.Looper
import android.os.Process
import android.util.Log
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidInputProtocol
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import kotlin.system.exitProcess

/** 由已授权 ADB 运行 APK 内代码；不安装额外 App，也不监听网络或本地公开 socket。 */
object DisplayInputServer {
    @JvmStatic fun main(args: Array<String>) {
        val input = DataInputStream(System.`in`)
        val output = DataOutputStream(System.out)
        try {
            check(Process.myUid() == 2000 || Process.myUid() == 0) { "实时输入需要 shell/root 身份" }
            require(args.size == 4)
            // app_process 没有 ActivityThread，必须显式初始化平台服务使用的主 Looper。
            @Suppress("DEPRECATION") Looper.prepareMainLooper()
            val info = AndroidDisplayInfo(args[1].toInt(), args[2].toInt(), args[3].toInt())
            DisplayInputEngine(DisplayInputInjector(args[0].toInt(), info), android.os.SystemClock::uptimeMillis).use { engine ->
                output.writeByte(1)
                output.writeInt(AndroidInputProtocol.MAGIC)
                output.flush()
                while (true) {
                    val request = try { AndroidInputProtocol.readRequest(input) } catch (_: EOFException) { break }
                    if (request is AndroidInputRequest.User && request.event !is AndroidTouchEvent.Move) {
                        Log.d("InfinityDisplayInput", "实时触摸 ${request.event.javaClass.simpleName}，通道延迟=${android.os.SystemClock.uptimeMillis() - request.event.time}ms")
                    }
                    output.write(AndroidInputProtocol.encode(engine.exchange(request)))
                    output.flush()
                }
            }
        } catch (error: Exception) {
            Log.e("InfinityDisplayInput", "实时输入通道退出", error)
            try { output.writeByte(0); output.writeUTF((error.cause?.message ?: error.message ?: error.javaClass.simpleName).take(1024)); output.flush() }
            catch (closed: Exception) { Log.d("InfinityDisplayInput", "输入连接已关闭", closed) }
            exitProcess(1)
        }
        exitProcess(0)
    }
}
