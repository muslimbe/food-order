package uz.jarvis.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import uz.jarvis.app.brain.JarvisBrain
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Listen -> think -> speak. One instance for the whole app, so the activity
 * and the floating button share the same conversation.
 * All public methods must be called on the main thread.
 */
class VoiceController(private val context: Context) : RecognitionListener {

    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    interface Listener {
        fun onState(state: State, detail: String) {}
        fun onUserSaid(text: String) {}
        fun onJarvisSaid(text: String) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val listeners = linkedSetOf<Listener>()
    private val settings = Settings(context)
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var brain: JarvisBrain? = null
    private var brainKey: String = ""

    /** A call or SMS waiting for the user's "ha". Set from the worker thread. */
    @Volatile private var pending: PendingAction? = null
    /** Told to Claude on the next request, e.g. that the call went through. */
    private var lastActionNote: String? = null
    private var listenAfterSpeech = false

    var state = State.IDLE
        private set

    fun addListener(l: Listener) { listeners += l; l.onState(state, "") }
    fun removeListener(l: Listener) { listeners -= l }

    /** Start listening, or stop whatever Jarvis is doing if it is busy. */
    fun toggle() {
        when (state) {
            State.IDLE -> listen()
            State.LISTENING -> { recognizer?.stopListening(); setState(State.IDLE, "") }
            State.SPEAKING -> { tts?.stop(); setState(State.IDLE, "") }
            State.THINKING -> Unit
        }
    }

    fun listen() {
        if (settings.apiKey.isBlank()) {
            setState(State.IDLE, "Avval sozlamalarda API kalitini kiriting.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            setState(State.IDLE, "Bu telefonda nutqni aniqlash xizmati yo'q (Google ilovasini o'rnating).")
            return
        }
        tts?.stop()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(this)
            recognizer = it
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        setState(State.LISTENING, "Eshityapman...")
        r.startListening(intent)
    }

    /** Type a request instead of speaking it. */
    fun send(text: String) {
        if (text.isBlank() || state == State.THINKING) return
        if (settings.apiKey.isBlank()) {
            setState(State.IDLE, "Avval sozlamalarda API kalitini kiriting.")
            return
        }
        listeners.forEach { it.onUserSaid(text) }
        handle(text)
    }

    fun newConversation() {
        pending = null
        lastActionNote = null
        brain?.reset()
        setState(State.IDLE, "Yangi suhbat boshlandi.")
    }

    /** Settings changed: rebuild the brain and speech output on next use. */
    fun reloadSettings() {
        brain = null
        tts?.shutdown(); tts = null; ttsReady = false
        recognizer?.destroy(); recognizer = null
    }

    /**
     * If a call or SMS is waiting, the user's words answer it here, in code:
     * only a clear "ha" runs it. Anything else cancels it.
     */
    private fun handle(text: String) {
        val p = pending
        if (p != null) {
            pending = null
            when {
                p.isFresh() && Confirm.isYes(text) -> {
                    val reply = try {
                        val r = p.run()
                        lastActionNote = p.doneNote
                        r
                    } catch (e: Exception) {
                        lastActionNote = "Amal bajarilmadi: ${e.message}"
                        "Bajarib bo'lmadi: ${e.message}"
                    }
                    say(reply)
                    return
                }
                Confirm.isNo(text) || !p.isFresh() -> {
                    lastActionNote = "Foydalanuvchi qo'ng'iroq yoki SMSni bekor qildi."
                    say("Bekor qilindi.")
                    return
                }
                else -> lastActionNote = "Foydalanuvchi qo'ng'iroq yoki SMSni tasdiqlamadi, u bekor qilindi."
            }
        }
        think(text)
    }

    private fun say(text: String) {
        listeners.forEach { it.onJarvisSaid(text) }
        speak(text)
    }

    private fun think(text: String) {
        setState(State.THINKING, "O'ylayapman...")
        val b = brainFor()
        val note = lastActionNote?.let { ", oxirgi amal: $it" } ?: ""
        lastActionNote = null
        val contextLine = "(Hozir: " +
            SimpleDateFormat("yyyy-MM-dd HH:mm, EEEE", Locale.US).format(Date()) +
            ", vaqt mintaqasi ${java.util.TimeZone.getDefault().id}$note)"
        worker.execute {
            var reply = try {
                b.ask(text, contextLine)
            } catch (e: Exception) {
                "Xato yuz berdi: ${e.message}"
            }
            main.post {
                // A call or SMS was prepared: ask with the app's own words, then listen for the answer.
                pending?.let {
                    reply = it.question + " Ha yoki yo'q deng."
                    listenAfterSpeech = true
                }
                say(reply)
            }
        }
    }

    private fun brainFor(): JarvisBrain {
        val key = settings.apiKey + "|" + settings.model + "|" + settings.webSearch
        brain?.let { if (key == brainKey) return it }
        brainKey = key
        val phone = PhoneActions(context) { pending = it }
        return JarvisBrain(settings.apiKey, settings.model, AndroidDeviceActions(context, phone), settings.webSearch)
            .also { brain = it }
    }

    private fun speak(text: String) {
        val engine = tts
        if (engine == null) {
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) { configureVoice(); speak(text) } else setState(State.IDLE, "Ovozli javob ishlamadi.")
            }.also { it.setOnUtteranceProgressListener(progress) }
            return
        }
        if (!ttsReady) { setState(State.IDLE, ""); return }
        setState(State.SPEAKING, "")
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-reply")
    }

    /** Uzbek voices are missing on many phones: fall back to Russian, then the phone's default. */
    private fun configureVoice() {
        val engine = tts ?: return
        val wanted = Locale.forLanguageTag(settings.language)
        val candidates = listOf(wanted, Locale.forLanguageTag("ru-RU"), Locale.getDefault())
        for (loc in candidates) {
            val r = engine.isLanguageAvailable(loc)
            if (r >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = loc
                if (loc != wanted) {
                    listeners.forEach { it.onState(state, "${wanted.displayLanguage} ovozi topilmadi, ${loc.displayLanguage} ovozi ishlatilmoqda.") }
                }
                return
            }
        }
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}
        override fun onDone(utteranceId: String?) {
            main.post {
                if (state == State.SPEAKING) setState(State.IDLE, "")
                if (listenAfterSpeech) { listenAfterSpeech = false; if (pending != null) listen() }
            }
        }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) { main.post { setState(State.IDLE, "") } }
    }

    private fun setState(s: State, detail: String) {
        state = s
        listeners.forEach { it.onState(s, detail) }
    }

    // RecognitionListener
    override fun onResults(results: Bundle?) {
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        if (text.isBlank()) { setState(State.IDLE, "Hech narsa eshitmadim."); return }
        listeners.forEach { it.onUserSaid(text) }
        handle(text)
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!text.isNullOrBlank()) listeners.forEach { it.onState(State.LISTENING, text) }
    }

    override fun onError(error: Int) {
        val msg = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Tushunmadim, qaytadan ayting."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofonga ruxsat berilmagan."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Nutqni aniqlash uchun internet kerak."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "Bu til nutqni aniqlashda yo'q. Sozlamalarda boshqa til tanlang."
            else -> "Nutqni aniqlashda xato ($error)."
        }
        setState(State.IDLE, msg)
    }

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
