package com.ririv.infinity.webui

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import uniffi.infinity_app_host.NativeSshPasswordStore
import uniffi.infinity_app_host.RpcBridgeException

/** Stores SSH passwords locally; only the encryption key lives in Android Keystore. */
internal class AndroidSshPasswordStore(context: Context) : NativeSshPasswordStore {
    private val directory = context.applicationContext.noBackupFilesDir.resolve("ssh-passwords")

    override fun contains(profileId: String): Boolean = secure { file(profileId).exists() }

    override fun read(profileId: String): String? = secure {
        val file = file(profileId)
        if (!file.exists()) return@secure null
        val encoded = file.readBytes()
        check(encoded.size > IV_BYTES + TAG_BITS / Byte.SIZE_BITS)
        val cipher = Cipher.getInstance(CIPHER).apply {
            val key = checkNotNull(keyStore().getKey(KEY_ALIAS, null) as? SecretKey)
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, encoded.copyOfRange(0, IV_BYTES)))
            updateAAD(profileId.toByteArray(Charsets.UTF_8))
        }
        val cleartext = cipher.doFinal(encoded, IV_BYTES, encoded.size - IV_BYTES)
        try {
            cleartext.toString(Charsets.UTF_8)
        } finally {
            cleartext.fill(0)
        }
    }

    override fun write(profileId: String, password: String): Unit = secure {
        val file = file(profileId)
        check(directory.isDirectory || directory.mkdirs())
        val cipher = Cipher.getInstance(CIPHER).apply {
            init(Cipher.ENCRYPT_MODE, keyForWriting())
            updateAAD(profileId.toByteArray(Charsets.UTF_8))
        }
        check(cipher.iv.size == IV_BYTES)
        val cleartext = password.toByteArray(Charsets.UTF_8)
        val ciphertext = try {
            cipher.doFinal(cleartext)
        } finally {
            cleartext.fill(0)
        }
        val temporary = Files.createTempFile(directory.toPath(), "pending-", ".encrypted")
        try {
            temporary.toFile().outputStream().use { output ->
                output.write(cipher.iv)
                output.write(ciphertext)
                output.fd.sync()
            }
            Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
        Unit
    }

    override fun remove(profileId: String): Unit = secure {
        val file = file(profileId)
        Files.deleteIfExists(file.toPath())
        Unit
    }

    private fun file(profileId: String): File {
        val name = UUID.fromString(profileId).toString()
        check(name == profileId)
        return directory.resolve(name)
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun keyForWriting(): SecretKey {
        val store = keyStore()
        if (store.containsAlias(KEY_ALIAS)) return checkNotNull(store.getKey(KEY_ALIAS, null) as? SecretKey)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private inline fun <T> secure(operation: () -> T): T {
        try {
            return operation()
        } catch (_: Exception) {
            // 不把平台异常原文或凭据送回 WebView。
            throw RpcBridgeException.Internal("Android SSH password store operation failed")
        }
    }

    private companion object {
        const val KEY_ALIAS = "infinity.ssh.passwords"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
