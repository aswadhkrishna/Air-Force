package com.airforce.boost

import com.airforce.boost.shell.AdbKeyStorage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AdbKeyStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loadOrCreateKeyPair_wrapsKeyAndReloadsSameIdentity() {
        val dir = tempFolder.newFolder("adb-keys")
        val cipher = JvmAesGcmCipher()
        val storage = AdbKeyStorage(dir, cipher = cipher) { _, _, _ -> }

        val (priv1, cert1) = storage.loadOrCreateKeyPair()
        val wrappedFile = File(dir, AdbKeyStorage.WRAPPED_KEY_FILE)
        val certFile = File(dir, AdbKeyStorage.CERT_FILE)
        val plainFile = File(dir, AdbKeyStorage.LEGACY_PLAIN_KEY_FILE)

        assertTrue(wrappedFile.exists())
        assertTrue(certFile.exists())
        assertFalse("Plaintext private key must not be written", plainFile.exists())
        assertFalse(
            "Wrapped file must not contain plaintext PKCS#8 bytes",
            wrappedFile.readBytes().contentEquals(priv1.encoded)
        )

        val (priv2, cert2) = storage.loadOrCreateKeyPair()
        assertArrayEquals(priv1.encoded, priv2.encoded)
        assertEquals(cert1, cert2)
    }

    @Test
    fun loadOrCreateKeyPair_migratesLegacyPlaintextKeyAndDeletesIt() {
        val dir = tempFolder.newFolder("adb-migrate")
        val cipher = JvmAesGcmCipher()
        val storage = AdbKeyStorage(dir, cipher = cipher) { _, _, _ -> }

        // First generate a valid pair, then simulate a legacy plaintext install
        val (origPriv, origCert) = storage.loadOrCreateKeyPair()
        val wrappedFile = File(dir, AdbKeyStorage.WRAPPED_KEY_FILE)
        val legacyFile = File(dir, AdbKeyStorage.LEGACY_PLAIN_KEY_FILE)
        assertTrue(wrappedFile.delete())
        legacyFile.writeBytes(origPriv.encoded)
        assertTrue(legacyFile.exists())

        val (migratedPriv, migratedCert) = storage.loadOrCreateKeyPair()
        assertArrayEquals(origPriv.encoded, migratedPriv.encoded)
        assertEquals(origCert, migratedCert)
        assertTrue("Wrapped key file must be created on migration", wrappedFile.exists())
        assertFalse("Legacy plaintext key must be deleted after migration", legacyFile.exists())

        // Subsequent load uses wrapped file cleanly
        val (reloadedPriv, reloadedCert) = storage.loadOrCreateKeyPair()
        assertArrayEquals(origPriv.encoded, reloadedPriv.encoded)
        assertEquals(origCert, reloadedCert)
    }

    private class JvmAesGcmCipher : AdbKeyStorage.KeyWrapCipher {
        private val secretKey: SecretKey = KeyGenerator.getInstance("AES").apply {
            init(256, SecureRandom())
        }.generateKey()

        override fun wrap(plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val ct = cipher.doFinal(plaintext)
            return ByteArray(2 + iv.size + ct.size).apply {
                this[0] = 1
                this[1] = iv.size.toByte()
                System.arraycopy(iv, 0, this, 2, iv.size)
                System.arraycopy(ct, 0, this, 2 + iv.size, ct.size)
            }
        }

        override fun unwrap(blob: ByteArray): ByteArray {
            val ivLen = blob[1].toInt() and 0xFF
            val iv = blob.copyOfRange(2, 2 + ivLen)
            val ct = blob.copyOfRange(2 + ivLen, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            return cipher.doFinal(ct)
        }
    }
}
