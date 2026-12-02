package com.airforce.boost.shell

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.airforce.boost.model.LogLevel
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists the Wireless ADB RSA-2048 identity in [filesDir] with the private key
 * encrypted (AES-GCM) under an Android Keystore key, migrating any legacy
 * plaintext `adb_private.pk8` file once and deleting it.
 */
internal class AdbKeyStorage(
    private val filesDir: File,
    private val cipher: KeyWrapCipher = AndroidKeystoreAesGcmCipher(),
    private val logger: (tag: String, level: LogLevel, message: String) -> Unit
) {
    internal interface KeyWrapCipher {
        fun wrap(plaintext: ByteArray): ByteArray
        fun unwrap(blob: ByteArray): ByteArray
    }

    fun loadOrCreateKeyPair(): Pair<PrivateKey, Certificate> {
        val wrappedFile = File(filesDir, WRAPPED_KEY_FILE)
        val legacyKeyFile = File(filesDir, LEGACY_PLAIN_KEY_FILE)
        val certFile = File(filesDir, CERT_FILE)

        if (wrappedFile.exists() && certFile.exists()) {
            val loaded = runCatching {
                val plainPkcs8 = cipher.unwrap(wrappedFile.readBytes())
                val priv = decodePrivateKey(plainPkcs8)
                val cert = decodeCertificate(certFile.readBytes())
                if (legacyKeyFile.exists()) {
                    legacyKeyFile.delete()
                }
                priv to cert
            }.onFailure { err ->
                logger("ADB", LogLevel.WARN, "Failed to load wrapped ADB keypair (${err.message}); regenerating.")
            }.getOrNull()
            if (loaded != null) return loaded
        }

        if (legacyKeyFile.exists() && certFile.exists()) {
            val migrated = runCatching {
                val legacyBytes = legacyKeyFile.readBytes()
                val priv = decodePrivateKey(legacyBytes)
                val cert = decodeCertificate(certFile.readBytes())
                writeWrappedKeyAtomically(wrappedFile, cipher.wrap(legacyBytes))
                if (!legacyKeyFile.delete()) {
                    logger("ADB", LogLevel.WARN, "Could not delete legacy plaintext ADB key after migration")
                } else {
                    logger("ADB", LogLevel.INFO, "Migrated legacy ADB key to Android Keystore AES-GCM")
                }
                priv to cert
            }.onFailure { err ->
                logger("ADB", LogLevel.WARN, "Failed to migrate legacy ADB keypair (${err.message}); regenerating.")
            }.getOrNull()
            if (migrated != null) return migrated
        }

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val kp = keyGen.generateKeyPair()

        val subject = X500Name("CN=AirForce,O=AirForceBoost")
        val notBefore = Date(System.currentTimeMillis() - 86_400_000L)
        val notAfter = Date(System.currentTimeMillis() + 3650L * 86_400_000L)
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            kp.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        runCatching {
            writeWrappedKeyAtomically(wrappedFile, cipher.wrap(kp.private.encoded))
            certFile.writeBytes(cert.encoded)
            if (legacyKeyFile.exists()) {
                legacyKeyFile.delete()
            }
        }.onFailure { err ->
            logger("ADB", LogLevel.WARN, "Could not persist wrapped ADB keypair: ${err.message}")
        }

        return kp.private to cert
    }

    private fun writeWrappedKeyAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (target.exists()) {
            target.delete()
        }
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun decodePrivateKey(pkcs8Bytes: ByteArray): PrivateKey =
        KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8Bytes))

    private fun decodeCertificate(derBytes: ByteArray): Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(derBytes))

    internal class AndroidKeystoreAesGcmCipher(
        private val alias: String = KEYSTORE_ALIAS
    ) : KeyWrapCipher {

        override fun wrap(plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)
            require(iv.size in 1..255) { "Unexpected GCM IV length ${iv.size}" }
            return ByteArray(2 + iv.size + ciphertext.size).apply {
                this[0] = FORMAT_VERSION
                this[1] = iv.size.toByte()
                System.arraycopy(iv, 0, this, 2, iv.size)
                System.arraycopy(ciphertext, 0, this, 2 + iv.size, ciphertext.size)
            }
        }

        override fun unwrap(blob: ByteArray): ByteArray {
            require(blob.size > 2) { "Wrapped key blob too short" }
            require(blob[0] == FORMAT_VERSION) { "Unsupported wrapped key version ${blob[0]}" }
            val ivLen = blob[1].toInt() and 0xFF
            require(ivLen > 0 && blob.size > 2 + ivLen) { "Corrupt wrapped key IV length" }
            val iv = blob.copyOfRange(2, 2 + ivLen)
            val ciphertext = blob.copyOfRange(2 + ivLen, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(ciphertext)
        }

        private fun getOrCreateSecretKey(): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(alias, null) as? SecretKey
            if (existing != null) return existing

            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }

    companion object {
        const val WRAPPED_KEY_FILE = "adb_private.enc"
        const val LEGACY_PLAIN_KEY_FILE = "adb_private.pk8"
        const val CERT_FILE = "adb_cert.der"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "airforce_adb_key_wrapper"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val FORMAT_VERSION: Byte = 1
    }
}
