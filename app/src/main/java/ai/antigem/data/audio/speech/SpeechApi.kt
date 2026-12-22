package ai.antigem.data.audio.speech

import ai.antigem.i18n.L
import android.util.Base64
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal enum class SpeechProblem { KEY, URL, VOICE, LANGUAGE, TEMPLATE, AUTH, LIMIT, AUDIO, NETWORK, DEVICE, REQUEST }
internal class SpeechFailure(val problem: SpeechProblem, val status: Int? = null) : Exception()

/** Never show server bodies or transport exception messages. Both can contain credentials or spoken text. */
internal fun Throwable.speechMessage(): String = when ((this as? SpeechFailure)?.problem) {
    SpeechProblem.KEY -> L.speech.keyError
    SpeechProblem.URL -> L.speech.urlError
    SpeechProblem.VOICE -> L.speech.voiceError
    SpeechProblem.LANGUAGE -> L.speech.languageError
    SpeechProblem.TEMPLATE -> L.speech.templateError
    SpeechProblem.AUTH -> L.speech.authError
    SpeechProblem.LIMIT -> L.speech.limitError
    SpeechProblem.AUDIO -> L.speech.audioError
    SpeechProblem.DEVICE -> L.components.readAloud.ttsUnavailable
    SpeechProblem.REQUEST -> L.speech.requestError((this as SpeechFailure).status.toString())
    else -> L.speech.networkError
}

internal data class SpeechVoice(val id: String, val name: String, val language: String = "")
internal data class VoicePage(val voices: List<SpeechVoice>, val next: String? = null)

internal object SpeechApi {
    private val http by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS).build()
    }
    private const val MAX_BYTES = 12 * 1024 * 1024
    private val json = "application/json".toMediaType()

    private fun request(profile: VoiceProfile, key: String, url: HttpUrl): Request.Builder {
        val origin = profile.origin ?: throw SpeechFailure(SpeechProblem.URL)
        if (url.newBuilder().encodedPath("/").query(null).build().toString() != "$origin/")
            throw SpeechFailure(SpeechProblem.URL)
        if (profile.keyOrigin.isNotBlank() && origin != profile.keyOrigin) throw SpeechFailure(SpeechProblem.KEY)
        val builder = Request.Builder().url(url)
        if (key.isBlank() && profile.provider != VoiceProvider.CUSTOM) throw SpeechFailure(SpeechProblem.KEY)
        try {
            when (profile.provider) {
                VoiceProvider.GOOGLE -> builder.header("X-Goog-Api-Key", key)
                VoiceProvider.ELEVEN -> builder.header("xi-api-key", key)
                VoiceProvider.CUSTOM -> if (key.isNotBlank()) {
                    val header = profile.authHeader.trim()
                    require(header.matches(Regex("[A-Za-z0-9_-]+")) &&
                        header.lowercase() !in setOf("host", "content-length", "transfer-encoding", "connection"))
                    builder.header(header, if (profile.bearer) "Bearer $key" else key)
                }
                else -> builder.header("Authorization", "Bearer $key")
            }
        } catch (_: IllegalArgumentException) {
            throw SpeechFailure(SpeechProblem.KEY)
        }
        return builder
    }

    internal fun speechRequest(p: VoiceProfile, key: String, text: String, rate: Float, pitch: Float): Request {
        if (p.origin == null) throw SpeechFailure(SpeechProblem.URL)
        val voice = p.voice.trim()
        val lang = p.language.trim()
        var url = p.endpoint.toHttpUrl()
        val body = when (p.provider) {
            VoiceProvider.DEVICE -> error("Device speech has no HTTP request")
            VoiceProvider.GOOGLE -> buildJsonObject {
                putJsonObject("input") { put("text", text) }
                putJsonObject("voice") {
                    put("languageCode", lang.ifBlank { "en-US" })
                    if (voice.isNotEmpty()) put("name", voice)
                }
                putJsonObject("audioConfig") {
                    put("audioEncoding", "MP3")
                    if (rate != 1f) put("speakingRate", rate.coerceIn(.25f, 4f))
                    if (pitch != 1f) put("pitch", (pitch - 1f) * 10f)
                }
            }
            VoiceProvider.OPENAI -> buildJsonObject {
                put("model", p.modelId)
                put("input", text)
                put("voice", voice.ifBlank { "alloy" })
                put("speed", rate.coerceIn(.25f, 4f))
                put("response_format", "mp3")
            }
            VoiceProvider.FISH -> buildJsonObject {
                put("text", text)
                if (voice.isNotEmpty()) put("reference_id", voice)
                if (lang.isNotEmpty()) put("language", lang)
                put("format", "mp3")
                put("mp3_bitrate", p.bitrate)
                if (rate != 1f) putJsonObject("prosody") { put("speed", rate.coerceIn(.5f, 2f)) }
            }
            VoiceProvider.ELEVEN -> {
                if (voice.isEmpty() || voice == "." || voice == "..") throw SpeechFailure(SpeechProblem.VOICE)
                url = url.newBuilder().addPathSegment(voice)
                    .addQueryParameter("output_format", "mp3_44100_${p.bitrate}").build()
                buildJsonObject {
                    put("text", text)
                    put("model_id", p.modelId)
                    if (p.hasLanguage && lang.isNotEmpty()) {
                        if (!lang.matches(Regex("[a-zA-Z]{2}"))) throw SpeechFailure(SpeechProblem.LANGUAGE)
                        put("language_code", lang.lowercase())
                    }
                    if (rate != 1f && p.modelId != "eleven_v4") putJsonObject("voice_settings") {
                        put("speed", rate.coerceIn(.7f, 1.2f))
                    }
                }
            }
            VoiceProvider.CUSTOM -> {
                if ("[[voice]]" in p.endpoint) {
                    if (!voice.matches(Regex("[A-Za-z0-9_-]+"))) throw SpeechFailure(SpeechProblem.VOICE)
                    url = p.endpoint.replace("[[voice]]", voice).toHttpUrl()
                }
                customBody(p, text, rate)
            }
        }
        val builder = request(p, key, url)
        if (p.provider == VoiceProvider.FISH) {
            if (!p.modelId.matches(Regex("[A-Za-z0-9._-]+"))) throw SpeechFailure(SpeechProblem.TEMPLATE)
            builder.header("model", p.modelId)
        }
        return builder.post(body.toString().toRequestBody(json)).build()
    }

    // Parse first, substitute only string values, then serialize. Quotes in a reply cannot change the JSON.
    private val variable = Regex("""\[\[(text|voice|model|language|speed|bitrate)\]\]""")
    internal fun customBody(p: VoiceProfile, text: String, rate: Float): JsonObject {
        var hasText = false
        fun fill(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.mapValues { fill(it.value) })
            is JsonArray -> JsonArray(value.map { fill(it) })
            is JsonPrimitive -> when {
                !value.isString -> value
                value.content == "[[speed]]" -> JsonPrimitive(rate)
                value.content == "[[bitrate]]" -> JsonPrimitive(p.bitrate)
                else -> JsonPrimitive(variable.replace(value.content) {
                    when (it.groupValues[1]) {
                        "text" -> { hasText = true; text }
                        "voice" -> p.voice.trim()
                        "model" -> p.modelId
                        "language" -> p.language.trim()
                        "speed" -> rate.toString()
                        else -> p.bitrate.toString()
                    }
                })
            }
        }
        return try {
            fill(Json.parseToJsonElement(p.template)).jsonObject.also { require(hasText) }
        } catch (_: Exception) {
            throw SpeechFailure(SpeechProblem.TEMPLATE)
        }
    }

    suspend fun synthesize(profiles: VoiceProfiles, p: VoiceProfile, text: String, rate: Float = 1f, pitch: Float = p.pitch): ByteArray =
        withContext(Dispatchers.IO) {
            val bytes = execute(speechRequest(p, profiles.key(p), text, rate, pitch))
            val path = when (p.provider) {
                VoiceProvider.GOOGLE -> "audioContent"
                VoiceProvider.CUSTOM -> p.audioPath.trim()
                else -> ""
            }
            if (path.isEmpty()) bytes else try {
                val audio = path.split('.').fold(Json.parseToJsonElement(bytes.decodeToString())) { obj, key ->
                    if (obj is JsonArray) obj[key.toInt()] else obj.jsonObject.getValue(key)
                }
                Base64.decode(audio.jsonPrimitive.content.substringAfter("base64,"), Base64.DEFAULT)
                    .also { require(it.isNotEmpty()) }
            } catch (_: Exception) {
                throw SpeechFailure(SpeechProblem.AUDIO)
            }
        }

    suspend fun voices(profiles: VoiceProfiles, p: VoiceProfile, query: String, mine: Boolean, page: String?): VoicePage =
        withContext(Dispatchers.IO) {
            val url = when (p.provider) {
                VoiceProvider.FISH -> "https://api.fish.audio/model".toHttpUrl().newBuilder().apply {
                    addQueryParameter("page_size", "30")
                    addQueryParameter("page_number", page ?: "1")
                    if (mine) addQueryParameter("self", "true")
                    if (query.isNotBlank()) addQueryParameter("title", query)
                }
                VoiceProvider.ELEVEN -> "https://api.elevenlabs.io/v2/voices".toHttpUrl().newBuilder().apply {
                    addQueryParameter("page_size", "30")
                    if (page != null) addQueryParameter("next_page_token", page)
                    if (query.isNotBlank()) addQueryParameter("search", query)
                }
                VoiceProvider.GOOGLE -> "https://texttospeech.googleapis.com/v1/voices".toHttpUrl().newBuilder()
                else -> error("No remote catalog")
            }
            val bytes = execute(request(p, profiles.key(p), url.build()).get().build())
            parseVoices(p.provider, bytes.decodeToString(), page)
        }

    internal fun parseVoices(provider: VoiceProvider, response: String, page: String?): VoicePage {
        val root = Json.parseToJsonElement(response).jsonObject
        val fish = provider == VoiceProvider.FISH
        val records = root.getValue(if (fish) "items" else "voices").jsonArray
        fun JsonObject.str(field: String) = this[field]?.jsonPrimitive?.contentOrNull.orEmpty()
        val voices = records.mapNotNull { item ->
            val row = item.jsonObject
            val id = row.str(when (provider) {
                VoiceProvider.FISH -> "_id"
                VoiceProvider.ELEVEN -> "voice_id"
                else -> "name"
            })
            if (id.isBlank()) return@mapNotNull null
            val name = row.str(if (fish) "title" else "name").ifBlank { id }
            val language = row["languageCodes"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
            SpeechVoice(id, name, language)
        }
        val number = page?.toIntOrNull() ?: 1
        val next = when {
            fish && records.isNotEmpty() && number * 30 < (root.str("accessible_upper_bound").toIntOrNull()
                ?: root.str("total").toIntOrNull() ?: 0) -> (number + 1).toString()
            provider == VoiceProvider.ELEVEN && root.str("has_more") == "true" ->
                root.str("next_page_token").ifBlank { null }
            else -> null
        }
        return VoicePage(voices, next)
    }

    private suspend fun execute(request: Request): ByteArray = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(SpeechFailure(SpeechProblem.NETWORK))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw SpeechFailure(when (it.code) {
                            401, 403 -> SpeechProblem.AUTH
                            402, 429 -> SpeechProblem.LIMIT
                            else -> SpeechProblem.REQUEST
                        }, it.code)
                        val body = it.body ?: throw SpeechFailure(SpeechProblem.AUDIO)
                        if (body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1L))
                            throw SpeechFailure(SpeechProblem.AUDIO)
                        body.bytes().also { bytes -> if (bytes.isEmpty()) throw SpeechFailure(SpeechProblem.AUDIO) }
                    }
                }
                cont.resumeWith(result)
            }
        })
    }
}
