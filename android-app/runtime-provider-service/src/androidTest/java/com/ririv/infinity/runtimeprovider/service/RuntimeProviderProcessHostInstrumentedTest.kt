package com.ririv.infinity.runtimeprovider.service

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeProviderProcessHostInstrumentedTest {
    @Test
    fun 双向流原样桥接到子进程标准输入输出() {
        RuntimeProviderProcessHost(
            launcher = RuntimeProviderProcessLauncher {
                LaunchedRuntimeProviderProcess(
                    ProcessBuilder("/system/bin/sh", "-c", "cat").start(),
                )
            },
        ).use { host ->
            val endpoints = ParcelFileDescriptor.createSocketPair()
            val providerEndpoint = endpoints[0]
            val clientEndpoint = endpoints[1]
            host.accept(RuntimeProviderCaller(uid = 1000), providerEndpoint)

            val writer = OutputStreamWriter(
                FileOutputStream(clientEndpoint.fileDescriptor),
            ).buffered()
            val reader = BufferedReader(
                InputStreamReader(FileInputStream(clientEndpoint.fileDescriptor)),
            )

            writer.appendLine("hello")
            writer.flush()
            assertEquals("hello", reader.readLine())

            clientEndpoint.close()
        }
    }
}
