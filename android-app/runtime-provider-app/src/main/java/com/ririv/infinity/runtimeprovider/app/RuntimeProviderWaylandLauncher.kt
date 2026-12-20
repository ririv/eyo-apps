package com.ririv.infinity.runtimeprovider.app

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.File
import java.util.UUID

/** Gives a newly started process its Wayland descriptor via a private socket. */
internal class RuntimeProviderWaylandLauncher(
    private val executable: File,
    private val socketDirectory: File,
) {
    fun start(builder: ProcessBuilder, channel: ParcelFileDescriptor): Process {
        check(socketDirectory.mkdirs() || socketDirectory.isDirectory) {
            "无法创建 Wayland 启动目录：$socketDirectory"
        }
        val socketFile = socketDirectory.resolve(UUID.randomUUID().toString().take(16))
        try {
            LocalSocket().use { bound ->
                bound.bind(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                LocalServerSocket(bound.fileDescriptor).use { listener ->
                    builder.command(listOf(executable.absolutePath, socketFile.absolutePath) + builder.command())
                    val process = builder.start()
                    try {
                        val ready = StructPollfd().apply {
                            fd = listener.fileDescriptor
                            events = OsConstants.POLLIN.toShort()
                        }
                        check(Os.poll(arrayOf(ready), 5_000) > 0 &&
                            (ready.revents.toInt() and OsConstants.POLLIN) != 0
                        ) {
                            "图形子进程未连接 Wayland FD 交接 socket"
                        }
                        listener.accept().use { it.sendWaylandDescriptor(channel) }
                        return process
                    } catch (error: Throwable) {
                        process.destroyForcibly()
                        throw error
                    }
                }
            }
        } finally {
            socketFile.delete()
        }
    }
}
