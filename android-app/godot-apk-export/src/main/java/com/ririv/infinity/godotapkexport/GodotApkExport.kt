package com.ririv.infinity.godotapkexport

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.ririv.infinity.godotplayer.GodotPreviewSource
import com.ririv.infinity.godotplayer.GodotProjectArchive
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Exports a game using the same runtime library as Infinity Player. */
object GodotApkExport {
    private const val TEMPLATE_ASSET = "godot-game-template.apk"
    private val applicationIdPattern = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")
    private val exportLock = Mutex()

    suspend fun write(
        context: Context,
        source: GodotPreviewSource,
        applicationId: String,
        label: String,
        output: File,
    ): File = exportLock.withLock {
        withContext(Dispatchers.IO) {
            require(applicationId.length <= 150 && applicationIdPattern.matches(applicationId)) { "APK 包名无效" }
            require(label.isNotBlank() && label.length <= 80 && label.none(Char::isISOControl)) { "APK 名称无效" }
            require(output.extension.equals("apk", ignoreCase = true)) { "导出路径须以 .apk 结尾" }
            require(!output.exists()) { "导出目标已存在：$output" }

            val parent = requireNotNull(output.parentFile)
            val session = Files.createTempDirectory(context.cacheDir.toPath(), "godot-apk-").toFile()
            try {
                val pack = GodotProjectArchive.write(session, source) { !it.toString().endsWith(".apk", ignoreCase = true) }
                val template = session.resolve("template.apk")
                context.assets.open(TEMPLATE_ASSET).use { input -> template.outputStream().use { input.copyTo(it) } }
                val unsigned = session.resolve("unsigned.apk")
                ZipFile(template).use { game ->
                    ZipFile(context.applicationInfo.sourceDir).use { player ->
                        GodotGameApk.write(game, player, pack, applicationId, label, unsigned)
                    }
                }
                currentCoroutineContext().ensureActive()
                val signed = session.resolve("signed.apk")
                signGame(applicationId, unsigned, signed)
                currentCoroutineContext().ensureActive()

                Files.createDirectories(parent.toPath())
                val staged = Files.createTempFile(parent.toPath(), ".godot-apk-", ".tmp")
                try {
                    signed.inputStream().use { input -> Files.newOutputStream(staged).use { input.copyTo(it) } }
                    Files.move(staged, output.toPath())
                } finally {
                    Files.deleteIfExists(staged)
                }
                output
            } finally {
                session.deleteRecursively()
            }
        }
    }

    private fun signGame(applicationId: String, input: File, output: File) {
        val alias = "godot-export:$applicationId"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            val parameters = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(parameters)
                generateKeyPair()
            }
        }
        val key = store.getKey(alias, null) as PrivateKey
        val certificate = store.getCertificate(alias) as X509Certificate
        val signer = ApkSigner.SignerConfig.Builder("Infinity", key, listOf(certificate)).build()
        ApkSigner.Builder(listOf(signer))
            .setInputApk(input)
            .setOutputApk(output)
            .setMinSdkVersion(26)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
        val verification = ApkVerifier.Builder(output).build().verify()
        check(verification.isVerified) { "导出的 APK 未通过签名校验：${verification.errors}" }
    }
}
