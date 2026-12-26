package dev.trailpulse.phone

import android.content.Context
import android.content.pm.ApplicationInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.trailpulse.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** Personal credentials and rotating tokens never enter the APK or a remote relay. */
class StravaClient private constructor(context: Context) {
    private val storage = EncryptedStravaStorage(context.applicationContext)
    private val setupFile = File(context.filesDir, "strava-credentials.json")
    private val allowDebugImport = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val engine by lazy { PersonalStrava(storage, StravaHttpApi()) }
    suspend fun connection() = withContext(Dispatchers.IO) { engine.connection() }
    suspend fun connect(clientId: String, secret: String): String = withContext(Dispatchers.IO) {
        engine.configure(clientId, secret)
        engine.authorizationUrl()
    }
    suspend fun authorize(callback: String) = withContext(Dispatchers.IO) { engine.authorize(callback) }
    suspend fun disconnect() = withContext(Dispatchers.IO) { engine.disconnect() }
    suspend fun upload(ride: Ride, tcx: String) = withContext(Dispatchers.IO) { engine.upload(ride, tcx) }
    suspend fun poll(rideId: String) = withContext(Dispatchers.IO) { engine.poll(rideId) }

    /** ADB run-as can provision a debug build without putting credentials in shell arguments. */
    suspend fun importLocalSetup(): String? = withContext(Dispatchers.IO) {
        if(!allowDebugImport) return@withContext null
        val file = setupFile
        if(!file.isFile) return@withContext null
        require(file.length() in 1..8192) { "The private Strava setup file is invalid." }
        val data = runCatching { wire.parseToJsonElement(file.readText()).jsonObject }.getOrNull()
            ?: error("Check that the private Strava setup file is valid JSON.")
        val id = data["client_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val secret = data["client_secret"]?.jsonPrimitive?.contentOrNull.orEmpty()
        require(secret.isNotBlank()) { "The private Strava setup file needs a client_secret." }
        engine.configure(id, secret)
        check(file.delete()) { "Credentials were encrypted, but the private import file could not be removed." }
        "Strava credentials imported. Tap Connect with Strava to approve uploads."
    }

    companion object {
        @Volatile private var instance: StravaClient? = null
        fun get(context: Context): StravaClient = instance ?: synchronized(this) {
            instance ?: StravaClient(context.applicationContext).also { instance = it }
        }
    }
}

private class EncryptedStravaStorage(context: Context): StravaStorage {
    private val file = AtomicFile(File(context.noBackupFilesDir, "strava-private.enc"))
    private fun key(): java.security.Key {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey("trailpulse-strava-direct", null) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("trailpulse-strava-direct", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    override fun read(): StravaPrivateState {
        if(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return StravaPrivateState()
        return try {
            val bytes = file.readFully()
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
            wire.decodeFromString<StravaPrivateState>(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
        } catch(_: Exception) {
            error("Saved Strava credentials could not be unlocked. Your recordings are unaffected.")
        }
    }
    override fun write(state: StravaPrivateState) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.iv + cipher.doFinal(wire.encodeToString(state).toByteArray())
        val stream = file.startWrite()
        try { stream.write(encrypted); file.finishWrite(stream) } catch(e: Exception) { file.failWrite(stream); throw e }
    }
}
