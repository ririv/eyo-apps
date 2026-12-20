package com.ririv.infinity.nativecli.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidRuntimeBundleManifestLoaderTest {
    @Test
    fun `解析显式 Android APK 契约`() {
        val loaded = AndroidRuntimeBundleManifestLoader.parse(validManifest())

        assertEquals("arm64-v8a", loaded.manifest.target.abi)
        assertEquals(26, loaded.manifest.target.apiLevel)
        assertEquals(RuntimeBundleFormat.AndroidApk, loaded.manifest.format)
        assertEquals(
            RuntimeBundleContentIdentity.Sha256("b".repeat(64)),
            loaded.manifest.contentIdentity,
        )
        assertEquals("CPython+Android", loaded.manifest.components.single().name)
        assertEquals("python3", loaded.manifest.commands.single().alias)
        assertEquals("pythonHome", loaded.manifest.environment.paths.single().name)
        assertEquals(64, loaded.installationIdentity.value.length)
    }

    @Test
    fun `拒绝 Android APK 格式中的旧系统库白名单`() {
        val invalid = validManifest().replace(
            "\"android_apk\": {}",
            "\"android_apk\": {\"system_libraries\": []}",
        )

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `拒绝 Android 不可执行的 asset 命令目标`() {
        val invalid = validManifest().replace(
            "\"target\": {\"native\": \"libpython_exec.so\"}",
            "\"target\": {\"asset\": \"cpython/bin/python\"}",
        )

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `拒绝未知顶层字段`() {
        val invalid = validManifest().replace(
            "\"schema_version\": 1,",
            "\"schema_version\": 1, \"legacy\": true,",
        )

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `拒绝非法内容身份`() {
        val invalid = validManifest().replace("\"${"b".repeat(64)}\"", "\"not-a-sha256\"")

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `安装身份同时覆盖内容和配置`() {
        val original = AndroidRuntimeBundleManifestLoader.parse(validManifest())
        val changed = AndroidRuntimeBundleManifestLoader.parse(
            validManifest().replace("\"alias\": \"python3\"", "\"alias\": \"python\""),
        )

        assertEquals(original.manifest.contentIdentity, changed.manifest.contentIdentity)
        assertNotEquals(original.installationIdentity, changed.installationIdentity)
    }

    @Test
    fun `拒绝环境变量引用未声明的 asset`() {
        val invalid = validManifest().replace(
            "\"paths\": {\"pythonHome\": {\"asset\": \"cpython/3.13\"}}",
            "\"paths\": {\"pythonHome\": {\"asset\": \"missing/runtime\"}}",
        )

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `runtime link 必须位于 asset tree 内部`() {
        val invalid = validManifest().replace(
            "\"runtime_links\": [],",
            """
            "runtime_links": [
              {
                "component": "CPython+Android",
                "path": "cpython/3.13/lib/python3.13",
                "target": {"native": "libpython_exec.so"}
              }
            ],
            """.trimIndent(),
        )

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `拒绝命令引用未声明的 native 文件`() {
        val invalid = validManifest().replace(
            "\"target\": {\"native\": \"libpython_exec.so\"}",
            "\"target\": {\"native\": \"libmissing.so\"}",
        )

        assertThrows(IllegalStateException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    @Test
    fun `拒绝同一环境变量使用两类所有权`() {
        val invalid = validManifest().replace(
            "\"paths\": {\"pythonHome\": {\"asset\": \"cpython/3.13\"}},",
            "\"paths\": {\"PYTHONUTF8\": {\"asset\": \"cpython/3.13\"}},",
        )

        assertThrows(IllegalArgumentException::class.java) {
            AndroidRuntimeBundleManifestLoader.parse(invalid)
        }
    }

    private fun validManifest(): String =
        """
        {
          "schema_version": 1,
          "content_sha256": "${"b".repeat(64)}",
          "target": {"android": {"abi": "arm64-v8a", "api_level": 26}},
          "format": {"android_apk": {}},
          "roots": {
            "native": "jniLibs/arm64-v8a",
            "assets": "assets/rivetoo-runtime"
          },
          "components": [
            {
              "name": "CPython+Android",
              "version": "3.13.12",
              "source": {"archive": {"sha256": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}}
            }
          ],
          "native": [
            {"component": "CPython+Android", "path": "libpython_exec.so"}
          ],
          "assets": [
            {"component": "CPython+Android", "path": "cpython/3.13/lib/python3.13"}
          ],
          "runtime_links": [],
          "commands": [
            {
              "component": "CPython+Android",
              "alias": "python3",
              "target": {"native": "libpython_exec.so"},
              "arguments": []
            }
          ],
          "environment": {
            "fixed": {"PYTHONUTF8": "1"},
            "paths": {"pythonHome": {"asset": "cpython/3.13"}},
            "prepend_paths": {"PATH": [{"commands": true}]}
          }
        }
        """.trimIndent()
}
