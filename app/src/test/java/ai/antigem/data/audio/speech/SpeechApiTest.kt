package ai.antigem.data.audio.speech

import kotlinx.serialization.json.*
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

/** Builds requests locally. No network, secrets, speech engine or provider account required. */
class SpeechApiTest {
    private fun request(profile: VoiceProfile, text: String = "Hello", speed: Float = 1f, key: String = "example") =
        SpeechApi.speechRequest(profile, key, text, speed, 1f)

    private fun Request.payload(): JsonObject {
        val buffer = Buffer()
        body!!.writeTo(buffer)
        return Json.parseToJsonElement(buffer.readUtf8()).jsonObject
    }

    @Test fun fishUsesReferenceIdAndModelHeader() {
        val req = request(VoiceProfile(VoiceProvider.FISH, voice = "ref", language = "fr", bitrate = 64, model = "s2-pro"))
        assertEquals("https://api.fish.audio/v1/tts", req.url.toString())
        assertEquals("Bearer example", req.header("Authorization"))
        assertEquals("s2-pro", req.header("model"))
        val body = req.payload()
        assertEquals(JsonPrimitive("ref"), body["reference_id"])
        assertEquals(JsonPrimitive(64), body["mp3_bitrate"])
        assertEquals(JsonPrimitive("fr"), body["language"])
        assertFalse(request(VoiceProfile(VoiceProvider.FISH)).payload().containsKey("reference_id"))
    }

    @Test fun elevenEncodesTheIdAndOmitsUnsupportedLanguage() {
        val p = VoiceProfile(VoiceProvider.ELEVEN, voice = "id/1", language = "hi", bitrate = 96)
        val req = request(p)
        assertEquals("https://api.elevenlabs.io/v1/text-to-speech/id%2F1?output_format=mp3_44100_96", req.url.toString())
        assertEquals("example", req.header("xi-api-key"))
        assertFalse(req.payload().containsKey("language_code"))
        val flash = request(p.copy(model = "eleven_flash_v2_5"), speed = 2f).payload()
        assertEquals(JsonPrimitive("hi"), flash["language_code"])
        assertEquals(1.2f, flash.getValue("voice_settings").jsonObject.getValue("speed").jsonPrimitive.float, .001f)
    }

    @Test fun existingEngineDefaultsArePreserved() {
        val google = request(VoiceProfile(VoiceProvider.GOOGLE))
        assertEquals("example", google.header("X-Goog-Api-Key"))
        assertNull(google.url.query)
        assertEquals(JsonPrimitive("en-US"), google.payload().getValue("voice").jsonObject["languageCode"])
        val openai = request(VoiceProfile(VoiceProvider.OPENAI))
        assertEquals("https://api.openai.com/v1/audio/speech", openai.url.toString())
        assertEquals(JsonPrimitive("tts-1"), openai.payload()["model"])
        assertEquals(JsonPrimitive("alloy"), openai.payload()["voice"])
    }

    @Test fun customSubstitutionsAreTypedEscapedAndNeverRecursive() {
        val text = "a \"quote\"\n[[voice]] \\ \$1"
        val p = VoiceProfile(VoiceProvider.CUSTOM, voice = "sample", model = "myModel",
            url = "https://voice.example/speech/[[voice]]", authHeader = "X-Api-Key", bearer = false,
            template = """{"input":[{"say":"[[text]]","speed":"[[speed]]"}],"rate":"[[bitrate]]","model":"[[model]]"}""")
        val req = request(p, text, 1.5f)
        assertEquals("https://voice.example/speech/sample", req.url.toString())
        assertEquals("example", req.header("X-Api-Key"))
        assertNull(req.header("Authorization"))
        val body = req.payload()
        val input = body.getValue("input").jsonArray.first().jsonObject
        assertEquals(JsonPrimitive(text), input["say"])
        assertEquals(JsonPrimitive(1.5f), input["speed"])
        assertEquals(JsonPrimitive(128), body["rate"])
        assertEquals(JsonPrimitive("myModel"), body["model"])
    }

    @Test fun rejectsMissingVoiceInvalidTemplateAndChangedOrigins() {
        val p = VoiceProfile(VoiceProvider.CUSTOM, url = "https://voice.example/say")
        assertNull(request(p, key = "").header("Authorization"))
        assertNull(p.copy(url = "http://voice.example/say").origin)
        assertNull(p.copy(url = "https://me:secret@voice.example/say").origin)
        assertEquals("http://127.0.0.1:8000", p.copy(url = "http://127.0.0.1:8000/say").origin)
        fun rejected(profile: VoiceProfile, problem: SpeechProblem) {
            val failure = runCatching { request(profile) }.exceptionOrNull()
            assertEquals(problem, (failure as? SpeechFailure)?.problem)
        }
        rejected(p.copy(keyOrigin = "https://another.example"), SpeechProblem.KEY)
        rejected(p.copy(template = """{"voice":"[[voice]]"}"""), SpeechProblem.TEMPLATE)
        rejected(VoiceProfile(VoiceProvider.ELEVEN), SpeechProblem.VOICE)
    }

    @Test fun catalogsKeepVoiceIdsLanguageAndPagination() {
        val fish = SpeechApi.parseVoices(VoiceProvider.FISH,
            """{"total":80,"items":[{"_id":"abc","title":"Alex"}]}""", null)
        assertEquals(VoicePage(listOf(SpeechVoice("abc", "Alex")), "2"), fish)
        val eleven = SpeechApi.parseVoices(VoiceProvider.ELEVEN,
            """{"voices":[{"voice_id":"id","name":"Test"}],"next_page_token":"cursor","has_more":true}""", null)
        assertEquals(VoicePage(listOf(SpeechVoice("id", "Test")), "cursor"), eleven)
        val google = SpeechApi.parseVoices(VoiceProvider.GOOGLE,
            """{"voices":[{"name":"en-US-A","languageCodes":["en-US"]}]}""", null)
        assertEquals("en-US", google.voices.single().language)
    }
}
