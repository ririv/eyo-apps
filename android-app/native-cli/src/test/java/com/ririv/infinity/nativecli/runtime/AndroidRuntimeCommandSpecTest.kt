package com.ririv.infinity.nativecli.runtime

import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidRuntimeCommandSpecTest {
    @Test
    fun `固定参数按参数边界编码且允许空参数`() {
        val encoded = AndroidRuntimeCommandSpec.encode(
            target = "/native/libnode_exec.so",
            fixedArguments = listOf("/runtime/npm cli.js", "", "it's-fixed"),
        )

        assertArrayEquals(
            ("/native/libnode_exec.so\u0000" +
                "/runtime/npm cli.js\u0000" +
                "\u0000" +
                "it's-fixed\u0000").toByteArray(),
            encoded,
        )
    }

    @Test
    fun `asset 固定参数验证暂存文件但写入最终安装路径`() {
        val sandbox = Files.createTempDirectory("runtime-command-arguments-test").toFile()
        try {
            val stagedAssetRoot = sandbox.resolve("bundle.tmp/assets")
            stagedAssetRoot.resolve("node/npm-cli.js").also { asset ->
                requireNotNull(asset.parentFile).mkdirs()
                asset.writeText("npm")
            }
            val installedAssetRoot = sandbox.resolve("bundle/assets")
            val command = AndroidRuntimeCommand(
                component = "nodejs",
                alias = "npm",
                target = AndroidRuntimeNativeCommandTarget("libnode_exec.so"),
                arguments = listOf(
                    AndroidRuntimeCommandArgument.Asset("node/npm-cli.js"),
                ),
            )

            assertEquals(
                listOf(installedAssetRoot.resolve("node/npm-cli.js").canonicalPath),
                AndroidRuntimeBundleInstaller.resolveAndroidRuntimeCommandArguments(
                    command = command,
                    stagedAssetRoot = stagedAssetRoot,
                    installedAssetRoot = installedAssetRoot,
                ),
            )
        } finally {
            sandbox.deleteRecursively()
        }
    }
}
