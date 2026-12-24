package uz.matnovoz.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.util.Log
import uz.gapi.gapiring.Gapiring
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Uzbek speech with Gapiring Edge, fully on the phone (no internet, no installed TTS engine).
 *
 * Gapiring by Gapi (https://gapi.uz), an adaptation of Kyutai Pocket TTS
 * (https://huggingface.co/kyutai/pocket-tts), CC BY 4.0. Library code: MIT.
 */
class GapiringEngine(
    context: Context,
    onInit: (Boolean) -> Unit,
) : SpeechEngine {

    companion object {
        const val ID = "gapiring"
        const val LABEL = "Gapiring Edge (o'zbekcha, internetsiz)"
        const val CREDIT = "Gapiring by Gapi (https://gapi.uz), an adaptation of Kyutai Pocket TTS " +
            "(https://huggingface.co/kyutai/pocket-tts), CC BY 4.0"
        const val SAMPLE_RATE = 24_000
        private const val TAG = "GapiringEngine"
        private const val THREADS = 2
        private const val SENTENCE_GAP_SEC = 0.12

        private val VOICES = listOf("f1" to "Ayol ovozi", "m1" to "Erkak ovozi")
        private val STYLES = listOf(
            Style("narrator", "book", "kitob o'qish"),
            Style("narrator", "news", "yangilik"),
            Style("narrator", "tale", "ertak"),
            Style("assistant_formal", "neutral", "rasmiy"),
            Style("assistant", "warm", "iliq suhbat"),
        )
    }

    private data class Style(val role: String, val manner: String, val label: String)

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val modelLock = Any()
    private val session = AtomicInteger(0)

    @Volatile private var model: Gapiring? = null
    @Volatile private var released = false
    @Volatile private var track: AudioTrack? = null

    @Volatile private var voice = VOICES[0].first
    @Volatile private var style = STYLES[0]
    @Volatile private var rate = 1f
    @Volatile private var pitch = 1f

    init {
        // The first start unpacks the model to the phone's storage, so it runs off the main thread.
        worker.execute {
            val ok = try {
                val created = Gapiring.create(appContext, THREADS)
                if (released) {
                    runCatching { created.close() }
                    false
                } else {
                    model = created
                    true
                }
            } catch (t: Throwable) {
                // For example a missing native library on an unsupported processor.
                Log.e(TAG, "Gapiring failed to start", t)
                false
            }
            mainHandler.post { if (!released) onInit(ok) }
        }
    }

    override fun voices(): List<VoiceOption> =
        VOICES.flatMap { (v, vLabel) ->
            STYLES.map { s -> VoiceOption(id(v, s), "$vLabel · ${s.label}", "uz", false) }
        }

    override fun currentVoiceId(): String = id(voice, style)

    override fun setVoice(id: String?): Boolean {
        if (id == null) {
            voice = VOICES[0].first
            style = STYLES[0]
            return true
        }
        val parts = id.split('|')
        if (parts.size != 3) return false
        val v = VOICES.firstOrNull { it.first == parts[0] } ?: return false
        val s = STYLES.firstOrNull { it.role == parts[1] && it.manner == parts[2] } ?: return false
        voice = v.first
        style = s
        return true
    }

    override fun setRate(rate: Float) {
        this.rate = rate
        applyParams(track)
    }

    override fun setPitch(pitch: Float) {
        this.pitch = pitch
        applyParams(track)
    }

    /** The model speaks a sentence or two per pass. */
    override fun maxInputLength(): Int = 300

    override fun speak(chunks: List<String>, startIndex: Int, listener: SpeechEngine.Listener) {
        val s = session.incrementAndGet()
        haltTrack()
        worker.execute { play(s, chunks, startIndex, listener) }
    }

    override fun stop() {
        session.incrementAndGet()
        haltTrack()
    }

    override fun synthesizeToWav(text: String, file: File): Boolean {
        val m = model ?: return false
        val prepared = UzbekText.prepare(text)
        if (prepared.isBlank()) return false
        val pieces = ArrayList<FloatArray>()
        synchronized(modelLock) {
            m.stream(prepared, voice, style.role, style.manner, 0, null, false, false) { pcm ->
                pieces.add(pcm.copyOf())
                !Thread.currentThread().isInterrupted
            }
        }
        if (Thread.interrupted()) throw InterruptedException()
        // A short silence after each piece, so the joined file has gaps between sentences.
        pieces.add(FloatArray((SENTENCE_GAP_SEC * SAMPLE_RATE).toInt()))
        writeWav(pieces, file)
        return file.length() > 44
    }

    override fun release() {
        released = true
        stop()
        worker.execute {
            synchronized(modelLock) {
                runCatching { model?.close() }
                model = null
            }
        }
        worker.shutdown()
    }

    // ---- playback ----

    private fun play(s: Int, chunks: List<String>, startIndex: Int, listener: SpeechEngine.Listener) {
        if (session.get() != s) return
        val m = model
        if (m == null) {
            post(s) { listener.onError("Gapiring modeli tayyor emas.") }
            return
        }
        if (startIndex > chunks.lastIndex) {
            post(s) { listener.onFinished() }
            return
        }
        val t = try {
            buildTrack()
        } catch (e: Exception) {
            post(s) { listener.onError("Ovozni ijro etib bo'lmadi: ${e.message}") }
            return
        }
        track = t
        // Frame where each chunk starts in the stream, so progress follows what is heard.
        val starts = AtomicLongArray(chunks.size).apply { for (i in 0 until length()) set(i, Long.MAX_VALUE) }
        var written = 0L
        val poller = object : Runnable {
            var shown = -1
            override fun run() {
                if (session.get() != s) return
                val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
                var current = -1
                for (i in startIndex until starts.length()) if (starts.get(i) <= head) current = i
                if (current >= 0 && current != shown) {
                    shown = current
                    listener.onChunkStart(current)
                }
                mainHandler.postDelayed(this, 150)
            }
        }
        try {
            applyParams(t)
            t.play()
            mainHandler.post(poller)
            for (i in startIndex..chunks.lastIndex) {
                if (session.get() != s) return
                starts.set(i, written)
                val text = UzbekText.prepare(chunks[i])
                if (text.isBlank()) continue
                var failed = false
                synchronized(modelLock) {
                    m.stream(text, voice, style.role, style.manner, 0, null, false, false) { pcm ->
                        if (session.get() != s) return@stream false
                        if (!writeAll(t, pcm, s)) {
                            failed = true
                            return@stream false
                        }
                        written += pcm.size
                        session.get() == s
                    }
                }
                if (failed && session.get() == s) {
                    post(s) { listener.onError("Ovoz qurilmasida xato yuz berdi.") }
                    return
                }
                val gap = FloatArray((SENTENCE_GAP_SEC * SAMPLE_RATE).toInt())
                if (writeAll(t, gap, s)) written += gap.size
            }
            if (session.get() != s) return
            // Silence after the end, so a short last piece is played out too.
            writeAll(t, FloatArray(SAMPLE_RATE / 4), s)
            var waited = 0
            while (session.get() == s && waited < 15_000) {
                val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(written)
                if (head >= written) break
                Thread.sleep(30)
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) waited += 30
            }
            post(s) { listener.onFinished() }
        } catch (e: InterruptedException) {
            // Stopped.
        } catch (e: Throwable) {
            Log.e(TAG, "Playback failed", e)
            post(s) { listener.onError("Gapiring ovoz chiqara olmadi: ${e.message}") }
        } finally {
            mainHandler.removeCallbacks(poller)
            if (track === t) track = null
            runCatching { t.pause(); t.flush() }
            runCatching { t.release() }
        }
    }

    /** Writes without blocking forever, so a stop takes effect at once. */
    private fun writeAll(t: AudioTrack, pcm: FloatArray, s: Int): Boolean {
        var offset = 0
        while (offset < pcm.size) {
            if (session.get() != s) return true
            val n = t.write(pcm, offset, minOf(4800, pcm.size - offset), AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) return false
            offset += n
            if (n == 0) Thread.sleep(15)
        }
        return true
    }

    private fun buildTrack(): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE * 4 / 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** Speed and pitch are applied by the player, so they change at once. */
    private fun applyParams(t: AudioTrack?) {
        t ?: return
        runCatching { t.playbackParams = PlaybackParams().setSpeed(rate).setPitch(pitch) }
            .onFailure { Log.w(TAG, "Speed or pitch not supported", it) }
    }

    private fun haltTrack() {
        track?.let { t -> runCatching { t.pause(); t.flush() } }
    }

    private fun post(s: Int, block: () -> Unit) {
        mainHandler.post { if (session.get() == s) block() }
    }

    private fun id(v: String, s: Style) = "$v|${s.role}|${s.manner}"

    // ---- WAV ----

    private fun writeWav(pieces: List<FloatArray>, file: File) {
        val samples = pieces.sumOf { it.size }
        val dataBytes = samples * 2
        BufferedOutputStream(FileOutputStream(file)).use { out ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataBytes)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1) // PCM
            header.putShort(1) // mono
            header.putInt(SAMPLE_RATE)
            header.putInt(SAMPLE_RATE * 2)
            header.putShort(2)
            header.putShort(16)
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataBytes)
            out.write(header.array())
            val buf = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
            for (p in pieces) {
                for (x in p) {
                    if (buf.remaining() < 2) {
                        out.write(buf.array(), 0, buf.position())
                        buf.clear()
                    }
                    val v = (x.coerceIn(-1f, 1f) * 32767f).toInt()
                    buf.putShort(v.toShort())
                }
            }
            out.write(buf.array(), 0, buf.position())
        }
    }
}
