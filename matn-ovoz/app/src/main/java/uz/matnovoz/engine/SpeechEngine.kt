package uz.matnovoz.engine

import java.io.File

/** One voice the user can pick. */
data class VoiceOption(
    val id: String,
    val label: String,
    val languageTag: String,
    val needsNetwork: Boolean,
) {
    val isUzbek: Boolean get() = languageTag.startsWith("uz", ignoreCase = true)
}

/** One speech engine (an installed Android TTS engine today, a server engine later). */
data class EngineOption(val id: String, val label: String)

/**
 * The seam between the app and whatever produces the sound.
 *
 * Phase 1: [AndroidTtsEngine] wraps the phone's own TextToSpeech engines (works offline).
 * Phase 2: a ServerTtsEngine can implement the same interface (send text, get audio back,
 * play it) so the screen, chunking, pause/resume and saving keep working unchanged.
 */
interface SpeechEngine {

    interface Listener {
        /** A chunk (usually one sentence) started playing. Called on the main thread. */
        fun onChunkStart(index: Int)

        /** The last chunk finished. Called on the main thread. */
        fun onFinished()

        /** Something went wrong. Called on the main thread. */
        fun onError(message: String)
    }

    fun voices(): List<VoiceOption>

    fun currentVoiceId(): String?

    /** Pass null for the engine's default voice. Returns false when the voice can't be used. */
    fun setVoice(id: String?): Boolean

    /** 1.0 is normal speed. */
    fun setRate(rate: Float)

    /** 1.0 is normal pitch. */
    fun setPitch(pitch: Float)

    /** The longest text one speak call may take. */
    fun maxInputLength(): Int

    /** Plays [chunks] in order, starting at [startIndex]. Replaces anything playing now. */
    fun speak(chunks: List<String>, startIndex: Int, listener: Listener)

    /** Stops playback. No more listener calls arrive for the stopped playback. */
    fun stop()

    /** Writes [text] as a WAV file. Blocks, so call it off the main thread. */
    fun synthesizeToWav(text: String, file: File): Boolean

    fun release()
}
