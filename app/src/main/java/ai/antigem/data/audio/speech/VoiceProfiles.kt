package ai.antigem.data.audio.speech

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
internal enum class VoiceProvider(val id: String, val models: List<String> = emptyList()) {
    DEVICE("android"),
    GOOGLE("google_cloud"),
    OPENAI("openai", listOf("tts-1", "tts-1-hd", "gpt-4o-mini-tts")),
    FISH("fish", listOf("s3-pro", "s3-pro-free", "s2.1-pro", "s2-pro", "drama-3")),
    ELEVEN("elevenlabs", listOf("eleven_multilingual_v2", "eleven_flash_v2_5", "eleven_turbo_v2_5", "eleven_v3")),
    CUSTOM("custom");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: DEVICE
    }
}

internal const val DEFAULT_TEMPLATE = """{"text":"[[text]]","voice":"[[voice]]"}"""

@Serializable
internal data class VoiceProfile(
    val provider: VoiceProvider,
    val voice: String = "",
    val voiceLabel: String = "",
    val workspaceOnly: Boolean = false,
    val language: String = "",
    val model: String = "",
    val bitrate: Int = 128,
    val pitch: Float = 1f,
    val url: String = "",
    val authHeader: String = "Authorization",
    val bearer: Boolean = true,
    val template: String = DEFAULT_TEMPLATE,
    val audioPath: String = "",
    val encryptedKey: String = "",
    val keyOrigin: String = ""
) {
    val online get() = provider != VoiceProvider.DEVICE
    val modelId get() = model.trim().ifEmpty { provider.models.firstOrNull().orEmpty() }
    val hasLanguage get() = when (provider) {
        VoiceProvider.OPENAI -> false
        VoiceProvider.ELEVEN -> modelId != "eleven_multilingual_v2"
        else -> true
    }
    val hasPitch get() = provider == VoiceProvider.DEVICE || provider == VoiceProvider.GOOGLE
    val hasBitrate get() = provider in listOf(VoiceProvider.FISH, VoiceProvider.ELEVEN, VoiceProvider.CUSTOM)
    val endpoint get() = when (provider) {
        VoiceProvider.DEVICE -> ""
        VoiceProvider.OPENAI -> url.trim().trimEnd('/').ifBlank { "https://api.openai.com/v1" } + "/audio/speech"
        VoiceProvider.GOOGLE -> "https://texttospeech.googleapis.com/v1/text:synthesize"
        VoiceProvider.FISH -> "https://api.fish.audio/v1/tts"
        VoiceProvider.ELEVEN -> "https://api.elevenlabs.io/v1/text-to-speech"
        VoiceProvider.CUSTOM -> url.trim()
    }

    // Voice IDs are allowed in the path, never in the server name.
    val origin: String? get() {
        val address = endpoint.toHttpUrlOrNull() ?: return null
        if (address.username.isNotEmpty() || address.password.isNotEmpty() || address.fragment != null) return null
        if (!address.isHttps && address.host !in setOf("localhost", "127.0.0.1", "::1")) return null
        return address.newBuilder().encodedPath("/").query(null).build().toString().removeSuffix("/")
    }
    val hasKey get() = keyOrigin.isNotBlank() && keyOrigin == origin
}

/** Each consumer owns a separate store. Only the active provider changes when switching. */
internal class VoiceProfiles(private val prefs: SharedPreferences, private val owner: String) {
    private val json = Json { ignoreUnknownKeys = true }
    private val selected = MutableStateFlow(load(VoiceProvider.fromId(prefs.getString("tts_engine", null))))
    val current = selected.asStateFlow()

    private fun slot(provider: VoiceProvider) = "speech_profile_" + provider.id

    fun load(provider: VoiceProvider): VoiceProfile {
        val saved = prefs.getString(slot(provider), null) ?: return VoiceProfile(provider)
        return runCatching { json.decodeFromString<VoiceProfile>(saved) }.getOrNull()
            ?.takeIf { it.provider == provider } ?: VoiceProfile(provider)
    }

    init {
        // Old Jarvis used one shared key. Bind it only to the service selected during migration.
        // Encryption is deferred until first use so startup never waits on Android Keystore.
        if (owner == "jarvis" && !prefs.contains("speech_migrated")) {
            val provider = selected.value.provider
            val legacy = VoiceProfile(provider,
                voice = prefs.getString("tts_voice", null).orEmpty(),
                language = prefs.getString("tts_language", null).orEmpty(),
                url = prefs.getString("tts_base_url", null).orEmpty(),
                model = prefs.getString("tts_model", null).orEmpty())
            val edit = prefs.edit().putBoolean("speech_migrated", true)
            val profile = if (provider in listOf(VoiceProvider.OPENAI, VoiceProvider.GOOGLE) &&
                !prefs.getString("tts_api_key", null).isNullOrBlank() && legacy.origin != null) {
                edit.putString("legacy_voice_owner", provider.id)
                legacy.copy(keyOrigin = legacy.origin.orEmpty())
            } else legacy
            edit.putString(slot(provider), json.encodeToString(profile)).apply()
            selected.value = profile
        }
    }

    @Synchronized fun select(provider: VoiceProvider) {
        prefs.edit().putString("tts_engine", provider.id).apply()
        selected.value = load(provider)
    }

    @Synchronized fun edit(provider: VoiceProvider, change: (VoiceProfile) -> VoiceProfile) {
        val value = change(if (selected.value.provider == provider) selected.value else load(provider))
        prefs.edit().putString(slot(provider), json.encodeToString(value)).apply()
        if (selected.value.provider == provider) selected.value = value
    }

    private fun binding(profile: VoiceProfile) = "$owner/${profile.provider.id}/${profile.keyOrigin}"

    suspend fun saveKey(profile: VoiceProfile, key: String): Unit = withContext(Dispatchers.IO) {
        val updated = profile.copy(keyOrigin = if (key.isBlank()) "" else requireNotNull(profile.origin))
        val secret = if (key.isBlank()) "" else VoiceKeys.encrypt(key.trim(), binding(updated))
        synchronized(this@VoiceProfiles) {
            val latest = load(profile.provider)
            check(latest.keyOrigin == profile.keyOrigin && latest.encryptedKey == profile.encryptedKey)
            val value = latest.copy(keyOrigin = updated.keyOrigin, encryptedKey = secret)
            val editor = prefs.edit().putString(slot(profile.provider), json.encodeToString(value))
            if (prefs.getString("legacy_voice_owner", null) == profile.provider.id) {
                editor.remove("legacy_voice_owner").remove("tts_api_key")
            }
            editor.apply()
            if (selected.value.provider == profile.provider) selected.value = value
        }
    }

    suspend fun key(profile: VoiceProfile): String {
        if (profile.keyOrigin.isBlank()) return ""
        if (!profile.hasKey) throw SpeechFailure(SpeechProblem.KEY)
        return try {
            withContext(Dispatchers.IO) {
                // A session can outlive the one-time migration of its snapshot.
                val stored = load(profile.provider)
                check(stored.keyOrigin == profile.keyOrigin && stored.origin == profile.origin)
                check(profile.encryptedKey.isEmpty() || profile.encryptedKey == stored.encryptedKey)
                if (stored.encryptedKey.isNotEmpty()) VoiceKeys.decrypt(stored.encryptedKey, binding(stored))
                else {
                    check(prefs.getString("legacy_voice_owner", null) == profile.provider.id)
                    val old = requireNotNull(prefs.getString("tts_api_key", null)).trim()
                    saveKey(profile, old)
                    old
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            throw SpeechFailure(SpeechProblem.KEY)
        }
    }

    companion object {
        private var chatStore: VoiceProfiles? = null
        @Synchronized fun chat(context: Context): VoiceProfiles = chatStore ?: VoiceProfiles(
            context.applicationContext.getSharedPreferences("chat_speech", Context.MODE_PRIVATE), "chat"
        ).also { chatStore = it }
    }
}

private object VoiceKeys {
    private const val ALIAS = "antigem.speech"
    @Synchronized private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun encrypt(value: String, binding: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(binding.encodeToByteArray())
        require(cipher.iv.size == 12)
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.encodeToByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(value: String, binding: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(binding.encodeToByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }
}
