package com.ririv.infinity.termux

internal object TermuxEnvironmentPaths {
    const val PREFIX = "/data/data/com.termux/files/usr"
    const val HOME = "/data/data/com.termux/files/home"
    const val SHELL = "$PREFIX/bin/sh"
    const val TMPDIR = "$PREFIX/tmp"
    const val PATH = "$PREFIX/bin"
}

/** Declares the stable environment contract owned by Termux. */
internal fun termuxEnvironment(): Map<String, String> = buildMap {
    put("PREFIX", TermuxEnvironmentPaths.PREFIX)
    put("HOME", TermuxEnvironmentPaths.HOME)
    put("SHELL", TermuxEnvironmentPaths.SHELL)
    put("TMPDIR", TermuxEnvironmentPaths.TMPDIR)
    put("PATH", TermuxEnvironmentPaths.PATH)
}
