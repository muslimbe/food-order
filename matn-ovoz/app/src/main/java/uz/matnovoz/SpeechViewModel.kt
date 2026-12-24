package uz.matnovoz

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import uz.matnovoz.engine.AndroidTtsEngine
import uz.matnovoz.engine.EngineOption
import uz.matnovoz.engine.GapiringEngine
import uz.matnovoz.engine.SpeechEngine
import uz.matnovoz.engine.VoiceOption
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** A value that is handled once (toasts and similar). */
class OneShot<T>(private val value: T) {
    private var used = false
    fun take(): T? = if (used) null else { used = true; value }
}

enum class EngineProblem { NO_ENGINE, INIT_FAILED, TIMEOUT, MODEL_FAILED }

class SpeechViewModel(app: Application) : AndroidViewModel(app) {

    enum class State { IDLE, PLAYING, PAUSED, SAVING }

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var saveJob: Future<*>? = null

    private var engine: SpeechEngine? = null
    private var chunks: List<Chunk> = emptyList()
    private var chunksText: String? = null
    private var currentIndex = 0
    private var pendingAutoPlay: String? = null

    private val _ready = MutableLiveData(false)
    val ready: LiveData<Boolean> = _ready

    private val _state = MutableLiveData(State.IDLE)
    val state: LiveData<State> = _state

    /** Current chunk (1-based) and chunk count, or null when nothing plays. */
    private val _progress = MutableLiveData<Pair<Int, Int>?>(null)
    val progress: LiveData<Pair<Int, Int>?> = _progress

    private val _engines = MutableLiveData<List<EngineOption>>(emptyList())
    val engines: LiveData<List<EngineOption>> = _engines

    private val _selectedEngine = MutableLiveData<String?>(null)
    val selectedEngine: LiveData<String?> = _selectedEngine

    private val _voices = MutableLiveData<List<VoiceOption>>(emptyList())
    val voices: LiveData<List<VoiceOption>> = _voices

    private val _selectedVoice = MutableLiveData<String?>(null)
    val selectedVoice: LiveData<String?> = _selectedVoice

    /** Why the engine isn't ready, or null when it is ready or still starting. */
    private val _engineProblem = MutableLiveData<EngineProblem?>(null)
    val engineProblem: LiveData<EngineProblem?> = _engineProblem

    /** True while the Gapiring model is being opened (the first time it is unpacked). */
    private val _loadingModel = MutableLiveData(false)
    val loadingModel: LiveData<Boolean> = _loadingModel

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentPackage: String? = null

    private val _message = MutableLiveData<OneShot<String>>()
    val message: LiveData<OneShot<String>> = _message

    var rate: Float = prefs.getFloat(KEY_RATE, 1.0f)
        private set
    var pitch: Float = prefs.getFloat(KEY_PITCH, 1.0f)
        private set

    val savedText: String get() = prefs.getString(KEY_TEXT, "") ?: ""

    private val playbackListener = object : SpeechEngine.Listener {
        override fun onChunkStart(index: Int) {
            currentIndex = index
            _progress.value = (index + 1) to chunks.size
        }

        override fun onFinished() {
            currentIndex = 0
            _state.value = State.IDLE
            _progress.value = null
        }

        override fun onError(message: String) {
            _state.value = State.IDLE
            _progress.value = null
            say(message)
        }
    }

    init {
        startEngine(prefs.getString(KEY_ENGINE, null) ?: GapiringEngine.ID)
    }

    private fun startEngine(engineId: String?) {
        engine?.release()
        engine = null
        mainHandler.removeCallbacksAndMessages(null)
        _ready.value = false
        _engineProblem.value = null
        _voices.value = emptyList()
        currentPackage = engineId
        _engines.value = engineOptions()

        if (engineId == GapiringEngine.ID) {
            _selectedEngine.value = GapiringEngine.ID
            _loadingModel.value = true
            var created: GapiringEngine? = null
            created = GapiringEngine(getApplication<Application>()) init@{ ok ->
                val e = created
                if (e == null || engine !== e) return@init
                _loadingModel.value = false
                if (!ok) {
                    _engineProblem.value = EngineProblem.MODEL_FAILED
                    return@init
                }
                onEngineReady(e, GapiringEngine.ID)
            }
            engine = created
            return
        }
        _loadingModel.value = false

        // With no TTS engine installed, TextToSpeech may never call back at all.
        if (installedEnginePackages().isEmpty()) {
            _engineProblem.value = EngineProblem.NO_ENGINE
            return
        }

        var created: AndroidTtsEngine? = null
        created = AndroidTtsEngine(getApplication<Application>(), engineId) init@{ ok ->
            val e = created
            if (e == null || engine !== e) return@init
            mainHandler.removeCallbacksAndMessages(null)
            if (!ok) {
                _engineProblem.value = EngineProblem.INIT_FAILED
                return@init
            }
            _engineProblem.value = null
            onEngineReady(e, engineId ?: e.defaultEnginePackage())
        }
        engine = created

        val started = created
        mainHandler.postDelayed({
            if (engine === started && _ready.value != true) {
                _engineProblem.value = EngineProblem.TIMEOUT
            }
        }, INIT_TIMEOUT_MS)
    }

    /** Gapiring first, then the TTS engines installed on the phone. */
    private fun engineOptions(): List<EngineOption> {
        val pm = getApplication<Application>().packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val installed = runCatching {
            pm.queryIntentServices(intent, 0).map {
                EngineOption(it.serviceInfo.packageName, it.loadLabel(pm).toString())
            }
        }.getOrDefault(emptyList())
        return (listOf(EngineOption(GapiringEngine.ID, GapiringEngine.LABEL)) + installed).distinctBy { it.id }
    }

    /** Packages of the TTS engines installed on the phone. */
    private fun installedEnginePackages(): List<String> {
        val pm = getApplication<Application>().packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        return runCatching { pm.queryIntentServices(intent, 0).map { it.serviceInfo.packageName } }
            .getOrDefault(emptyList())
    }

    /** Tries again, for example after the user installed an engine. */
    fun retryEngine() {
        stop()
        startEngine(currentPackage)
    }

    /** Called when the screen comes back: picks up an engine installed meanwhile. */
    fun onScreenResumed() {
        val problem = _engineProblem.value ?: return
        if (problem == EngineProblem.MODEL_FAILED) return
        if (problem == EngineProblem.NO_ENGINE && installedEnginePackages().isEmpty()) return
        retryEngine()
    }

    private fun onEngineReady(e: SpeechEngine, selectedId: String?) {
        _selectedEngine.value = selectedId

        val voices = e.voices()
        _voices.value = voices
        val saved = prefs.getString(KEY_VOICE, null)
        val pick = when {
            saved != null && voices.any { it.id == saved } -> saved
            else -> voices.firstOrNull { it.isUzbek && !it.needsNetwork }?.id
                ?: voices.firstOrNull { it.isUzbek }?.id
        }
        if (pick != null) e.setVoice(pick) else e.setVoice(null)
        _selectedVoice.value = e.currentVoiceId() ?: pick
        e.setRate(rate)
        e.setPitch(pitch)
        _ready.value = true

        pendingAutoPlay?.let {
            pendingAutoPlay = null
            play(it)
        }
    }

    fun selectEngine(enginePackage: String) {
        if (enginePackage == _selectedEngine.value && _ready.value == true) return
        stop()
        prefs.edit().putString(KEY_ENGINE, enginePackage).remove(KEY_VOICE).apply()
        _selectedEngine.value = enginePackage
        startEngine(enginePackage)
    }

    fun selectVoice(id: String) {
        if (id == _selectedVoice.value) return
        val e = engine ?: return
        if (e.setVoice(id)) {
            _selectedVoice.value = id
            prefs.edit().putString(KEY_VOICE, id).apply()
            restartIfPlaying()
        } else {
            say("Bu ovozni ishlatib bo'lmadi.")
            _selectedVoice.value = e.currentVoiceId()
        }
    }

    fun updateRate(value: Float) {
        rate = value
        prefs.edit().putFloat(KEY_RATE, value).apply()
        engine?.setRate(value)
        restartIfPlaying()
    }

    fun updatePitch(value: Float) {
        pitch = value
        prefs.edit().putFloat(KEY_PITCH, value).apply()
        engine?.setPitch(value)
        restartIfPlaying()
    }

    fun saveText(text: String) {
        prefs.edit().putString(KEY_TEXT, text).apply()
    }

    /** Text shared from another app: read it as soon as the engine is ready. */
    fun playWhenReady(text: String) {
        if (_ready.value == true) play(text) else pendingAutoPlay = text
    }

    /** Play, or continue from the paused sentence when the text hasn't changed. */
    fun play(text: String) {
        val e = engine
        if (e == null || _ready.value != true) {
            if (_engineProblem.value != null) {
                say("Ovoz dvijogi ishlamayapti. Avval dvijok o'rnating yoki sozlamalarni tekshiring.")
                return
            }
            pendingAutoPlay = text
            say("Ovoz dvijogi tayyorlanmoqda...")
            return
        }
        if (_state.value == State.SAVING) return
        val resume = _state.value == State.PAUSED && text == chunksText
        if (!resume) {
            chunks = TextChunker.split(text, e.maxInputLength(), targetLen = 120)
            chunksText = text
            currentIndex = 0
        }
        if (chunks.isEmpty()) {
            say("Avval matn kiriting.")
            return
        }
        _state.value = State.PLAYING
        _progress.value = (currentIndex + 1) to chunks.size
        e.speak(chunks.map { it.text }, currentIndex, playbackListener)
    }

    fun pause() {
        if (_state.value != State.PLAYING) return
        engine?.stop()
        _state.value = State.PAUSED
    }

    fun stop() {
        engine?.stop()
        saveJob?.cancel(true)
        saveJob = null
        currentIndex = 0
        _progress.value = null
        _state.value = State.IDLE
    }

    private fun restartIfPlaying() {
        if (_state.value == State.PLAYING) {
            engine?.speak(chunks.map { it.text }, currentIndex, playbackListener)
        }
    }

    /** Writes the whole text as one WAV file to [uri]. */
    fun saveToUri(uri: Uri, text: String) {
        val e = engine
        if (e == null || _ready.value != true) {
            say("Ovoz dvijogi hali tayyor emas.")
            return
        }
        val fileChunks = TextChunker.split(text, e.maxInputLength(), targetLen = 1500)
        if (fileChunks.isEmpty()) {
            say("Avval matn kiriting.")
            return
        }
        stop()
        _state.value = State.SAVING
        val app = getApplication<Application>()
        saveJob = executor.submit(Runnable {
            val dir = File(app.cacheDir, "tts_parts").apply { deleteRecursively(); mkdirs() }
            try {
                val files = mutableListOf<File>()
                for ((i, chunk) in fileChunks.withIndex()) {
                    if (Thread.currentThread().isInterrupted) return@Runnable
                    _progress.postValue((i + 1) to fileChunks.size)
                    val part = File(dir, "part_$i.wav")
                    if (!e.synthesizeToWav(chunk.text, part)) {
                        throw IllegalStateException("Ovoz dvijogi faylga yoza olmadi")
                    }
                    files.add(part)
                }
                val out = app.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Faylni ochib bo'lmadi")
                out.use { WavMerger.merge(files, it) }
                post("Audio fayl saqlandi.")
            } catch (ex: InterruptedException) {
                // Stopped by the user.
            } catch (ex: Exception) {
                post("Saqlab bo'lmadi: ${ex.message}")
            } finally {
                dir.deleteRecursively()
                _progress.postValue(null)
                _state.postValue(State.IDLE)
            }
        })
    }

    private fun say(text: String) {
        _message.value = OneShot(text)
    }

    private fun post(text: String) {
        _message.postValue(OneShot(text))
    }

    override fun onCleared() {
        mainHandler.removeCallbacksAndMessages(null)
        saveJob?.cancel(true)
        executor.shutdownNow()
        engine?.release()
        engine = null
    }

    companion object {
        // A new key, so the first start of this version uses Gapiring.
        private const val KEY_ENGINE = "engine_v2"
        private const val KEY_VOICE = "voice"
        private const val KEY_RATE = "rate"
        private const val KEY_PITCH = "pitch"
        private const val KEY_TEXT = "text"
        private const val INIT_TIMEOUT_MS = 10_000L
    }
}
