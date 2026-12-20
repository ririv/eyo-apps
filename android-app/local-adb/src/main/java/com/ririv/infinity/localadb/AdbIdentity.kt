package com.ririv.infinity.localadb

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/** Keeps the ADB identity private to the app and outside Android backups. */
internal data class AdbIdentity(val key: PrivateKey, val certificate: X509Certificate) {
    companion object {
        fun load(context: Context): AdbIdentity {
            val file = AtomicFile(context.noBackupFilesDir.resolve("local-adb-identity"))
            if (file.baseFile.exists()) {
                return DataInputStream(file.openRead()).use { input ->
                    fun bytes(): ByteArray {
                        val size = input.readInt()
                        require(size in 1..16384) { "ADB 身份文件格式无效" }
                        return ByteArray(size).also(input::readFully)
                    }
                    val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes()))
                    val certificate = CertificateFactory.getInstance("X.509")
                        .generateCertificate(bytes().inputStream()) as X509Certificate
                    require(input.read() == -1) { "ADB 身份文件包含多余数据" }
                    AdbIdentity(key, certificate)
                }
            }
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val subject = X500Name("CN=Infinity Local ADB")
            val now = System.currentTimeMillis()
            val holder = JcaX509v3CertificateBuilder(
                subject, BigInteger(128, SecureRandom()),
                Date(now - 60_000), Date(now + 10L * 365 * 24 * 60 * 60 * 1000),
                subject, pair.public,
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(holder.encoded.inputStream()) as X509Certificate
            val output = file.startWrite()
            try {
                val data = DataOutputStream(output)
                for (bytes in listOf(pair.private.encoded, certificate.encoded)) {
                    data.writeInt(bytes.size)
                    data.write(bytes)
                }
                data.flush()
                file.finishWrite(output)
            } catch (error: Exception) {
                file.failWrite(output)
                throw error
            }
            return AdbIdentity(pair.private, certificate)
        }
    }
}
