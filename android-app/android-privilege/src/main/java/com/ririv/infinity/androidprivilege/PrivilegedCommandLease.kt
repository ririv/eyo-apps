package com.ririv.infinity.androidprivilege

import android.os.IBinder
import android.os.Bundle
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Exposes a bounded, owner-scoped command stream over Binder. */
internal class PrivilegedCommandLease private constructor(
    private val process: PrivilegedCommandProcess,
    private val owner: IBinder,
    private val requireCaller: () -> Unit,
) : IPrivilegedCommand.Stub() {
    private val released = AtomicBoolean()
    private val death = IBinder.DeathRecipient {
        if (released.compareAndSet(false, true)) process.close()
    }

    init {
        try {
            owner.linkToDeath(death, 0)
        } catch (error: Exception) {
            process.close()
            throw error
        }
    }

    override fun poll(): Bundle {
        requireCaller()
        return process.poll().toBundle()
    }

    override fun terminate() {
        requireCaller()
        process.terminate()
    }

    override fun close() {
        requireCaller()
        if (!released.compareAndSet(false, true)) return
        try { owner.unlinkToDeath(death, 0) } finally { process.close() }
    }

    companion object {
        fun start(argv: Array<String>, cwd: String, owner: IBinder, requireCaller: () -> Unit): PrivilegedCommandLease {
            require(argv.isNotEmpty() && argv[0].startsWith("/") && argv.none { '\u0000' in it }) {
                "Android Shell 必须使用绝对可执行路径，参数不能包含 NUL"
            }
            require(argv.sumOf { it.length.toLong() } <= 65536) { "Android Shell 命令参数超过上限" }
            require(cwd.startsWith("/") && '\u0000' !in cwd) { "Android Shell 工作目录无效" }
            val child = ProcessBuilder(argv.toList()).directory(File(cwd)).start()
            return try {
                PrivilegedCommandLease(PrivilegedCommandProcess(child), owner, requireCaller)
            } catch (error: Exception) {
                child.destroyForcibly()
                throw error
            }
        }
    }
}

private fun PrivilegedCommandProcess.Poll.toBundle() = Bundle().apply {
    when (val poll = this@toBundle) {
        is PrivilegedCommandProcess.Poll.Running -> {
            putByteArray("stdout", poll.stdout)
            putByteArray("stderr", poll.stderr)
        }
        is PrivilegedCommandProcess.Poll.Completed -> {
            putByteArray("stdout", poll.stdout)
            putByteArray("stderr", poll.stderr)
            putInt("exitCode", poll.exitCode)
        }
        is PrivilegedCommandProcess.Poll.Failed -> putString("error", poll.message)
    }
}
