package com.ririv.infinity.termux

import org.junit.Assert.assertEquals
import org.junit.Test

class TermuxEnvironmentTest {
    @Test
    fun declaresOnlyCanonicalTermuxEnvironment() {
        assertEquals(
            mapOf(
                "PREFIX" to "/data/data/com.termux/files/usr",
                "HOME" to "/data/data/com.termux/files/home",
                "SHELL" to "/data/data/com.termux/files/usr/bin/sh",
                "TMPDIR" to "/data/data/com.termux/files/usr/tmp",
                "PATH" to "/data/data/com.termux/files/usr/bin",
            ),
            termuxEnvironment(),
        )
    }
}
