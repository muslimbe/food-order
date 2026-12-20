package uz.matnovoz.engine

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline speech through Android's TextToSpeech. Which languages work depends on the
 * engines installed on the phone (Google TTS, Samsung TTS, RHVoice and so on).
 *
 * @param enginePackage the engine to use, or null for the phone's default engine.
 */
class AndroidTtsEngine(
    context: Context,
    enginePackage: String?,
    onInit: (Boolean) -> Unit,
) : SpeechEngine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val session = AtomicInteger(0)
    private val fileCounter = AtomicInteger(0)
    private val fileLatches = ConcurrentHashMap<String, CountDownLatch>()
    private val fileResults = ConcurrentHashMap<String, Boolean>()

    @Volatile private var listener: SpeechEngine.Listener? = null
    @Volatile private var lastIndex = -1
    @Volatile private var released = false

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val (s, index) = parse(utteranceId) ?: return
            if (s != session.get()) return
            mainHandler.post { if (s == session.get()) listener?.onChunkStart(index) }
        }

        override fun onDone(utteranceId: String?) {
            if (finishFile(utteranceId, true)) return
            val (s, index) = parse(utteranceId) ?: return
            if (s != session.get() || index != lastIndex) return
            mainHandler.post { if (s == session.get()) listener?.onFinished() }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            onError(utteranceId, TextToSpeech.ERROR)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (finishFile(utteranceId, false)) return
            val (s, _) = parse(utteranceId) ?: return
            if (s != session.get()) return
            mainHandler.post {
                if (s == session.get()) listener?.onError(errorText(errorCode))
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            finishFile(utteranceId, false)
        }
    }

    private val tts: TextToSpeech = TextToSpeech(
        context.applicationContext,
        { status ->
            mainHandler.post {
                if (!released) {
                    if (status == TextToSpeech.SUCCESS) {
                        ttsOrNull()?.setOnUtteranceProgressListener(progressListener)
                    }
                    onInit(status == TextToSpeech.SUCCESS)
                }
            }
        },
        enginePackage,
    )

    init {
        tts.setOnUtteranceProgressListener(progressListener)
    }

    private fun ttsOrNull(): TextToSpeech? = if (released) null else tts

    /** Engines installed on the phone. */
    fun installedEngines(): List<EngineOption> =
        runCatching { tts.engines.map { EngineOption(it.name, it.label) } }.getOrDefault(emptyList())

    /** The package of the engine this instance actually runs. */
    fun defaultEnginePackage(): String? = runCatching { tts.defaultEngine }.getOrNull()

    override fun voices(): List<VoiceOption> {
        val voices: Set<Voice> = runCatching { tts.voices }.getOrNull() ?: return emptyList()
        return voices
            .filter { voice ->
                // Skip voices whose data isn't downloaded yet.
                val features = runCatching { voice.features }.getOrNull() ?: emptySet()
                !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }
            .map { voice ->
                val language = voice.locale.getDisplayName(Locale.getDefault())
                    .replaceFirstChar { it.titlecase(Locale.getDefault()) }
                val network = voice.isNetworkConnectionRequired
                val label = buildString {
                    append(language)
                    append(" · ")
                    append(voice.name)
                    if (network) append(" (internet kerak)")
                }
                VoiceOption(voice.name, label, voice.locale.toLanguageTag(), network)
            }
            .sortedWith(compareBy({ !it.isUzbek }, { it.needsNetwork }, { it.label }))
    }

    override fun currentVoiceId(): String? = runCatching { tts.voice?.name }.getOrNull()

    override fun setVoice(id: String?): Boolean {
        return runCatching {
            if (id == null) {
                val default = tts.defaultVoice ?: return true
                tts.setVoice(default) == TextToSpeech.SUCCESS
            } else {
                val voice = tts.voices?.firstOrNull { it.name == id } ?: return false
                tts.setVoice(voice) == TextToSpeech.SUCCESS
            }
        }.getOrDefault(false)
    }

    override fun setRate(rate: Float) {
        tts.setSpeechRate(rate)
    }

    override fun setPitch(pitch: Float) {
        tts.setPitch(pitch)
    }

    override fun maxInputLength(): Int =
        minOf(TextToSpeech.getMaxSpeechInputLength(), 3000)

    override fun speak(chunks: List<String>, startIndex: Int, listener: SpeechEngine.Listener) {
        val s = session.incrementAndGet()
        this.listener = listener
        lastIndex = chunks.lastIndex
        if (startIndex > chunks.lastIndex) {
            mainHandler.post { if (s == session.get()) listener.onFinished() }
            return
        }
        for (i in startIndex..chunks.lastIndex) {
            val mode = if (i == startIndex) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val result = tts.speak(chunks[i], mode, null, "s${s}_$i")
            if (result != TextToSpeech.SUCCESS) {
                session.incrementAndGet()
                tts.stop()
                mainHandler.post { listener.onError("Ovoz dvijogi matnni qabul qilmadi.") }
                return
            }
        }
    }

    override fun stop() {
        session.incrementAndGet()
        runCatching { tts.stop() }
    }

    override fun synthesizeToWav(text: String, file: File): Boolean {
        val id = "f_${fileCounter.incrementAndGet()}"
        val latch = CountDownLatch(1)
        fileLatches[id] = latch
        val result = runCatching { tts.synthesizeToFile(text, Bundle(), file, id) }
            .getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            fileLatches.remove(id)
            return false
        }
        val finished = latch.await(3, TimeUnit.MINUTES)
        fileLatches.remove(id)
        val ok = fileResults.remove(id) == true
        return finished && ok && file.length() > 44
    }

    override fun release() {
        released = true
        session.incrementAndGet()
        listener = null
        fileLatches.values.forEach { it.countDown() }
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
    }

    private fun finishFile(utteranceId: String?, ok: Boolean): Boolean {
        if (utteranceId == null || !utteranceId.startsWith("f_")) return false
        fileResults[utteranceId] = ok
        fileLatches[utteranceId]?.countDown()
        return true
    }

    private fun parse(utteranceId: String?): Pair<Int, Int>? {
        if (utteranceId == null || !utteranceId.startsWith("s")) return null
        val parts = utteranceId.substring(1).split('_')
        if (parts.size != 2) return null
        val s = parts[0].toIntOrNull() ?: return null
        val index = parts[1].toIntOrNull() ?: return null
        return s to index
    }

    private fun errorText(code: Int): String = when (code) {
        TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT ->
            "Bu ovoz internet talab qiladi. Boshqa ovoz tanlang."
        TextToSpeech.ERROR_NOT_INSTALLED_YET ->
            "Ovoz ma'lumotlari hali yuklanmagan."
        TextToSpeech.ERROR_INVALID_REQUEST ->
            "Ovoz dvijogi so'rovni rad etdi."
        else -> "Ovoz dvijogida xato yuz berdi (kod $code)."
    }
}
