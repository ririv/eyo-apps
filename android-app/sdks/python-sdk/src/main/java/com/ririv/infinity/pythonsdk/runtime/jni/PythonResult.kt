package com.ririv.infinity.pythonsdk.runtime.jni

data class PythonResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
)
