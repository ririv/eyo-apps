package com.ririv.infinity.phonecontrol

import android.os.Binder
import com.ririv.infinity.androidprivilege.IDisplayPrivilegeService
import com.ririv.infinity.androidprivilege.IPrivilegedCommand

/** A command executor pinned to the Android permission source the user selected. */
class AndroidShellExecutor internal constructor(
    private val service: IDisplayPrivilegeService,
    private val requireCurrent: () -> Unit,
) {
    fun start(argv: List<String>, cwd: String): Process {
        requireCurrent()
        val owner = Binder()
        val command = service.startCommand(argv.toTypedArray(), cwd, owner)
        val process = Process(command, owner, requireCurrent)
        try {
            requireCurrent()
        } catch (error: Exception) {
            process.closeAfter(error)
            throw error
        }
        return process
    }

    sealed interface Poll {
        data class Running(val stdout: ByteArray, val stderr: ByteArray) : Poll
        data class Completed(val stdout: ByteArray, val stderr: ByteArray, val exitCode: Int) : Poll
    }

    class Process internal constructor(
        private val command: IPrivilegedCommand,
        @Suppress("unused") private val owner: Binder,
        private val requireCurrent: () -> Unit,
    ) : AutoCloseable {
        fun poll(): Poll {
            requireActiveLease()
            val result = command.poll()
            result.getString("error")?.let { error(it) }
            val stdout = checkNotNull(result.getByteArray("stdout"))
            val stderr = checkNotNull(result.getByteArray("stderr"))
            return if (result.containsKey("exitCode")) Poll.Completed(stdout, stderr, result.getInt("exitCode"))
            else Poll.Running(stdout, stderr)
        }

        // 权限撤销后只能回收进程，不能再读取或把输入送给它。
        fun terminate() = command.terminate()
        override fun close() = command.close()

        private fun requireActiveLease() {
            try {
                requireCurrent()
            } catch (error: Exception) {
                closeAfter(error)
                throw error
            }
        }

        internal fun closeAfter(error: Exception) {
            try {
                close()
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
        }
    }
}
