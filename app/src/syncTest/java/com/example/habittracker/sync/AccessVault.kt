package com.example.habittracker.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AccessVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "home-access-v1"))
    private val alias = "habittracker.sync.v1"
    private val algorithm = "AES/GCM/NoPadding"

    private fun key(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").run {
        load(null)
        getKey(alias, null) as? SecretKey
    }

    private fun createKey() = KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        generateKey()
    }

    fun load(): Access? {
        if (!file.baseFile.exists()) return null
        try {
            val bytes = file.readFully()
            val cipher = Cipher.getInstance(algorithm)
            cipher.init(Cipher.DECRYPT_MODE, key() ?: stop(Failure.KEY), GCMParameterSpec(128, bytes, 0, 12))
            val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
            return Access(Endpoint.parse(json.getString("server"), json.getString("spki")),
                json.getString("device").uuid(), json.getString("token"))
        } catch (_: Exception) {
            stop(Failure.KEY)
        }
    }

    fun save(access: Access, lost: Boolean) {
        try {
            val cipher = Cipher.getInstance(algorithm)
            cipher.init(Cipher.ENCRYPT_MODE, if (lost) createKey() else key() ?: createKey())
            check(cipher.iv.size == 12)
            val json = JSONObject().put("server", access.endpoint.origin).put("spki", access.endpoint.pin)
                .put("device", access.device.toString()).put("token", access.token)
            val sealed = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
            val output = file.startWrite()
            try {
                output.write(cipher.iv)
                output.write(sealed)
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
            check(load()?.token == access.token)
        } catch (_: Exception) {
            stop(Failure.SAVE)
        }
    }
}
