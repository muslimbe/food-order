package uz.jarvis.app

import android.content.Context
import uz.jarvis.app.brain.JarvisBrain

/** Settings live only on the phone (app-private storage), never in the repository. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis", Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(v) = prefs.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = prefs.getString("model", JarvisBrain.DEFAULT_MODEL) ?: JarvisBrain.DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim().ifEmpty { JarvisBrain.DEFAULT_MODEL }).apply()

    /** BCP-47 tag for speech recognition and speech output, e.g. uz-UZ. */
    var language: String
        get() = prefs.getString("language", "uz-UZ") ?: "uz-UZ"
        set(v) = prefs.edit().putString("language", v).apply()

    var webSearch: Boolean
        get() = prefs.getBoolean("web_search", true)
        set(v) = prefs.edit().putBoolean("web_search", v).apply()

    /** Address of the Jarvis relay, e.g. https://jarvis-relay.onrender.com */
    var relayUrl: String
        get() = prefs.getString("relay_url", "") ?: ""
        set(v) = prefs.edit().putString("relay_url", v.trim().trimEnd('/')).apply()

    /** JARVIS_PHONE_KEY from the relay's settings. */
    var phoneKey: String
        get() = prefs.getString("phone_key", "") ?: ""
        set(v) = prefs.edit().putString("phone_key", v.trim()).apply()

    var bridgeOn: Boolean
        get() = prefs.getBoolean("bridge_on", false)
        set(v) = prefs.edit().putBoolean("bridge_on", v).apply()
}
