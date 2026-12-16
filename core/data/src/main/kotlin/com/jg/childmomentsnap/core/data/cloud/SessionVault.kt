package com.jg.childmomentsnap.core.data.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

internal class Session(
    val userId: String,
    val access: String,
    val refresh: String,
    val expires: Long,
    val readOnly: Boolean = true
) {
    fun withReadOnly(value: Boolean) = Session(userId, access, refresh, expires, value)

    fun stored() = JSONObject()
        .put("user", JSONObject().put("id", userId))
        .put("access_token", access)
        .put("refresh_token", refresh)
        .put("expires_at", expires)
        .put("device_read_only", readOnly)

    companion object {
        fun parse(json: JSONObject) = Session(
            json.getJSONObject("user").getString("id"),
            json.getString("access_token"),
            json.getString("refresh_token"),
            json.getLong("expires_at"),
            json.optBoolean("device_read_only", true)
        )
    }
}

internal interface SessionVault {
    fun read(): Session?
    fun store(session: Session?)
}

@Singleton
internal class DeviceVault @Inject constructor(
    @ApplicationContext context: Context,
    settings: ServiceSettings
) : SessionVault {
    private val file = AtomicFile(File(context.noBackupFilesDir, "moments-login"))
    private val aad = settings.url.toByteArray()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun read(): Session? = safeRunCatching {
        val bytes = file.readFully()
        require(bytes.size > 12)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(aad)
        val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        Session.parse(json)
    }.getOrNull()

    override fun store(session: Session?) {
        if (session == null) {
            file.delete()
            return
        }
        val json = session.stored()
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad)
        check(cipher.iv.size == 12)
        val encrypted = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    companion object {
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val KEY = "moments.auth.v1"
    }
}
