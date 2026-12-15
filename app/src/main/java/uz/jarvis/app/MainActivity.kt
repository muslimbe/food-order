package uz.jarvis.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity(), VoiceController.Listener {

    private lateinit var settings: Settings
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var talk: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)

        status = findViewById(R.id.status)
        log = findViewById(R.id.log)
        logScroll = findViewById(R.id.log_scroll)
        talk = findViewById(R.id.talk)

        talk.setOnClickListener { withMic { jarvis.toggle() } }
        findViewById<Button>(R.id.send).setOnClickListener {
            val box = findViewById<EditText>(R.id.typed)
            jarvis.send(box.text.toString())
            box.setText("")
        }
        findViewById<Button>(R.id.new_chat).setOnClickListener {
            jarvis.newConversation()
            log.text = ""
        }
        findViewById<Button>(R.id.overlay).setOnClickListener { startOverlay() }

        val key = findViewById<EditText>(R.id.api_key)
        val model = findViewById<EditText>(R.id.model)
        val lang = findViewById<RadioGroup>(R.id.language)
        val web = findViewById<CheckBox>(R.id.web_search)
        key.setText(settings.apiKey)
        model.setText(settings.model)
        web.isChecked = settings.webSearch
        lang.check(
            when (settings.language) {
                "ru-RU" -> R.id.lang_ru
                "en-US" -> R.id.lang_en
                else -> R.id.lang_uz
            }
        )
        findViewById<Button>(R.id.save).setOnClickListener {
            settings.apiKey = key.text.toString()
            settings.model = model.text.toString()
            settings.webSearch = web.isChecked
            settings.language = when (lang.checkedRadioButtonId) {
                R.id.lang_ru -> "ru-RU"
                R.id.lang_en -> "en-US"
                else -> "uz-UZ"
            }
            jarvis.reloadSettings()
            Toast.makeText(this, "Saqlandi", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.settings_panel).visibility =
            if (settings.apiKey.isBlank()) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.toggle_settings).setOnClickListener {
            val p = findViewById<View>(R.id.settings_panel)
            p.visibility = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        handleAssist(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAssist(intent)
    }

    /** Opened as the phone's assistant (long-press Home / assistant gesture): start listening. */
    private fun handleAssist(intent: Intent?) {
        val a = intent?.action
        if (a == Intent.ACTION_ASSIST || a == Intent.ACTION_VOICE_COMMAND) {
            withMic { if (jarvis.state == VoiceController.State.IDLE) jarvis.listen() }
        }
    }

    override fun onStart() {
        super.onStart()
        jarvis.addListener(this)
    }

    override fun onStop() {
        jarvis.removeListener(this)
        super.onStop()
    }

    override fun onState(state: VoiceController.State, detail: String) {
        talk.text = when (state) {
            VoiceController.State.IDLE -> "Gapirish"
            VoiceController.State.LISTENING -> "Tinglayapman... (to'xtatish)"
            VoiceController.State.THINKING -> "O'ylayapman..."
            VoiceController.State.SPEAKING -> "Gapiryapman (to'xtatish)"
        }
        if (detail.isNotBlank() || state == VoiceController.State.IDLE) status.text = detail
    }

    override fun onUserSaid(text: String) = append("Siz: $text")
    override fun onJarvisSaid(text: String) = append("Jarvis: $text")

    private fun append(line: String) {
        log.append(if (log.text.isEmpty()) line else "\n\n$line")
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun startOverlay() {
        if (!AndroidSettings.canDrawOverlays(this)) {
            Toast.makeText(this, "Jarvis uchun \"boshqa ilovalar ustida ko'rsatish\"ga ruxsat bering", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        withMic {
            startForegroundService(Intent(this, OverlayService::class.java))
            Toast.makeText(this, "J tugmasi ekranda. Istalgan ilovada bosib gapiring.", Toast.LENGTH_LONG).show()
        }
    }

    private var pendingAction: (() -> Unit)? = null

    /** Runs [action] once the microphone (and on Android 13+, notification) permission is granted. */
    private fun withMic(action: () -> Unit) {
        val needed = buildList {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) { action(); return }
        pendingAction = action
        requestPermissions(needed.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val action = pendingAction
        pendingAction = null
        if (mic) action?.invoke() else status.text = "Jarvis ishlashi uchun mikrofon ruxsati kerak."
    }
}
