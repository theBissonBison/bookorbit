package app.perigee.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.dbl
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** A voice that can read: one installed on this phone, or one the server offers. */
data class VoiceInfo(val id: String, val provider: String?, val providerName: String, val name: String, val locale: String, val gender: String?) {
    val onPhone: Boolean get() = provider == null
    val group: String get() = Locale.forLanguageTag(locale).let { l -> l.getDisplayLanguage(Locale.getDefault()).ifBlank { locale } + (l.getDisplayCountry(Locale.getDefault()).ifBlank { null }?.let { " ($it)" } ?: "") }
    val line: String get() = if (onPhone) "On this phone" else listOfNotNull(gender?.replaceFirstChar(Char::uppercase)?.ifBlank { null }, providerName).joinToString(" · ")
    val json: J get() = joSet("id" to id, "provider" to provider, "providerName" to providerName, "name" to name, "locale" to locale, "gender" to gender)

    companion object {
        fun of(j: J): VoiceInfo? = j.s("id")?.let { VoiceInfo(it, j.s("provider"), j.str("providerName"), j.str("name"), j.str("locale", "en-US"), j.s("gender")) }
    }
}

/** A word of a spoken sentence: where it is in the text, and when it is heard. */
data class Spoken(val from: Int, val to: Int, val startMs: Long)
data class Clip(val file: File, val words: List<Spoken>, val startMs: Long = 0, val endMs: Long? = null)

object Voices {
    private lateinit var context: Context
    private var engine: TextToSpeech? = null
    private var ready = CompletableDeferred<Boolean>()

    fun init(c: Context) { context = c.applicationContext }

    private suspend fun engine(): TextToSpeech? {
        if (engine == null) withContext(Dispatchers.Main) { if (engine == null) { ready = CompletableDeferred(); engine = TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }.apply { setOnUtteranceProgressListener(Progress) } } }
        return if (withTimeoutOrNull(8000) { ready.await() } == true) engine else null
    }

    suspend fun phone(): List<VoiceInfo> = withContext(Dispatchers.IO) {
        val e = engine() ?: return@withContext emptyList()
        val found = runCatching { e.voices.orEmpty() }.getOrDefault(emptySet()).filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        found.groupBy { it.locale.toLanguageTag() }.toSortedMap().flatMap { (tag, list) -> list.sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name }).mapIndexed { i, v -> VoiceInfo(v.name, null, "On this phone", "Voice ${i + 1}", tag, null) } }
    }

    suspend fun server(): List<VoiceInfo> = Api.get("/tts/voices").let { e -> e.objects().ifEmpty { e.objOrEmpty().a("voices") } }.map { VoiceInfo(it.str("id"), it.str("providerId"), it.str("providerName", "Server"), it.s("name")?.ifBlank { null } ?: it.str("shortName"), it.s("locale")?.ifBlank { null } ?: it.str("language", "en-US"), it.s("gender")) }

    // Sentences become small sound files, so every kind of voice plays, pauses and speeds up the same way.

    private class Job(val done: (Result<List<Triple<Int, Int, Int>>>) -> Unit) { val ranges = ArrayList<Triple<Int, Int, Int>>(); var rate = 24_000 }
    private val jobs = ConcurrentHashMap<String, Job>()

    private object Progress : UtteranceProgressListener() {
        override fun onStart(id: String) = Unit
        override fun onBeginSynthesis(id: String, rate: Int, format: Int, channels: Int) { jobs[id]?.rate = rate }
        override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { jobs[id]?.ranges?.add(Triple(start, end, frame)) }
        override fun onDone(id: String) { jobs.remove(id)?.let { j -> j.done(Result.success(j.ranges.map { Triple(it.first, it.second, (it.third * 1000L / j.rate).toInt()) })) } }
        @Deprecated("Deprecated in Java") override fun onError(id: String) { jobs.remove(id)?.done?.invoke(Result.failure(IOException("This voice could not read the text"))) }
        override fun onError(id: String, code: Int) { jobs.remove(id)?.done?.invoke(Result.failure(IOException("This voice could not read the text"))) }
    }

    suspend fun speak(text: String, voice: VoiceInfo, folder: File): Clip = if (voice.onPhone) speakOnPhone(text, voice, folder) else speakOnServer(text, voice, folder)

    private suspend fun speakOnPhone(text: String, voice: VoiceInfo, folder: File): Clip {
        val e = engine() ?: throw IOException("This phone has no voices installed")
        val id = UUID.randomUUID().toString()
        val file = File(folder, "$id.wav")
        val ranges = suspendCancellableCoroutine { next ->
            jobs[id] = Job { r -> if (next.isActive) r.fold({ next.resume(it) }, { next.resumeWith(Result.failure(it)) }) }
            synchronized(e) {
                runCatching { e.voices?.firstOrNull { it.name == voice.id }?.let { e.voice = it } ?: e.setLanguage(Locale.forLanguageTag(voice.locale)) }
                e.setSpeechRate(1f)
                if (e.synthesizeToFile(text, android.os.Bundle(), file, id) != TextToSpeech.SUCCESS) { jobs.remove(id); next.resumeWith(Result.failure(IOException("This voice could not read the text"))) }
            }
        }
        return Clip(file, ranges.map { Spoken(it.first, it.second, it.third.toLong()) })
    }

    private suspend fun speakOnServer(text: String, voice: VoiceInfo, folder: File): Clip {
        val body = jo("text" to text.take(5000), "voiceId" to voice.id, "providerId" to voice.provider, "speed" to 1, "format" to "mp3")
        if (Session.full && voice.provider !in plain) try {
            val answer = Api.post("/tts/synthesize/captioned", body).objOrEmpty()
            val file = File(folder, "${UUID.randomUUID()}.${answer.str("format", "mp3")}")
            withContext(Dispatchers.IO) { file.writeBytes(Base64.decode(answer.str("audio"), Base64.DEFAULT)) }
            return Clip(file, place(text, answer.a("words").map { it.str("word") to (it.dbl("startTime") * 1000).toLong() }))
        } catch (e: ApiError) {
            // Not every speech service knows when each word is spoken.
            if (e.status !in setOf(400, 404, 422, 501, 502)) throw e
            voice.provider?.let { plain += it }
        }
        val file = File(folder, "${UUID.randomUUID()}.mp3")
        withContext(Dispatchers.IO) {
            Api.send(Api.request("POST", "/tts/synthesize", okhttp3.RequestBody.Companion.run { body.toString().toByteArray().toRequestBody(Api.JSON_TYPE) }).build()).use { r ->
                if (!r.isSuccessful) throw app.perigee.net.errorOf(r.code, r.body.string())
                file.outputStream().use { r.body.byteStream().copyTo(it) }
            }
        }
        return Clip(file, emptyList())
    }
    private val plain = ConcurrentHashMap.newKeySet<String>()

    /** Finds each timed word in the text, in order. */
    internal fun place(text: String, words: List<Pair<String, Long>>): List<Spoken> {
        var at = 0
        return words.mapNotNull { (word, ms) ->
            val w = word.trim().trim { !it.isLetterOrDigit() }.ifEmpty { return@mapNotNull null }
            val i = text.indexOf(w, at, ignoreCase = true)
            if (i < 0) null else { at = i + w.length; Spoken(i, at, ms) }
        }
    }
}
