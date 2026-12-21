package com.ccssh.android.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import mobile.KeyStoreBridge
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore implementation of Go's mobile.KeyStoreBridge.
 * Wraps the cc-ssh vault auto-unlock key using AES-256-GCM inside AndroidKeyStore.
 */
class AndroidKeyStoreBridge(dataDir: File) : KeyStoreBridge {
    private val blobFile = File(dataDir, "machine.ks")
    private val alias = "cc_ssh_vault_kek_v1"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    override fun exists(): Boolean = blobFile.exists() && blobFile.length() > 16

    override fun deleteKey() {
        if (blobFile.exists()) {
            blobFile.delete()
        }
    }

    override fun writeKey(key: ByteArray) {
        blobFile.parentFile?.mkdirs()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(key)
        val out = ByteArray(1 + iv.size + ct.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        blobFile.writeBytes(out)
    }

    override fun readKey(): ByteArray {
        val raw = blobFile.readBytes()
        require(raw.size > 13) { "corrupted keystore blob" }
        val ivLen = raw[0].toInt() and 0xFF
        val iv = raw.copyOfRange(1, 1 + ivLen)
        val ct = raw.copyOfRange(1 + ivLen, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }
}
