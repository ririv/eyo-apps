package com.ririv.infinity

import android.content.Context
import com.ririv.infinity.localadb.LocalAdbSession
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import com.ririv.infinity.virtualdisplay.AndroidInputReply
import com.ririv.infinity.virtualdisplay.AndroidInputProtocol
import com.ririv.infinity.virtualdisplay.AndroidInputSession
import java.io.DataInputStream
import java.util.concurrent.locks.ReentrantLock

/** 同一个 APK 的常驻 shell 输入端；不写入或执行额外二进制文件。 */
internal object AdbDisplayInputSession {
    fun open(context: Context, adb: LocalAdbSession, info: AndroidDisplayInfo): AndroidInputSession {
        val started = android.os.SystemClock.uptimeMillis()
        val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
        val process = adb.openProcess("CLASSPATH='$apk' app_process / --nice-name=infinity-display-input com.ririv.infinity.androidprivilege.DisplayInputServer ${context.applicationInfo.uid} ${info.displayId} ${info.width} ${info.height}")
        try {
            process.request(5000) { input, _ ->
                val response = DataInputStream(input)
                check(response.readUnsignedByte() == 1) { response.readUTF() }
                check(response.readInt() == AndroidInputProtocol.MAGIC) { "副屏输入协议版本不匹配" }
            }
        } catch (error: Exception) { process.close(); throw error }
        android.util.Log.d("InfinityDisplayTouch", "实时输入通道就绪，准备耗时=${android.os.SystemClock.uptimeMillis() - started}ms")
        return object : AndroidInputSession {
            private val lock = ReentrantLock(true)
            override fun exchange(request: AndroidInputRequest): AndroidInputReply {
                // 只串行化一次短请求，不在 Agent 整段滑动期间持锁。
                lock.lockInterruptibly()
                try {
                    return process.request(1000) { input, output ->
                        output.write(AndroidInputProtocol.encode(request))
                        output.flush()
                        AndroidInputProtocol.readReply(DataInputStream(input))
                    }
                } finally { lock.unlock() }
            }
            override fun close() = process.close()
        }
    }
}
