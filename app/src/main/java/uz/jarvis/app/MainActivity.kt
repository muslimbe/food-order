package uz.jarvis.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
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

        status = view(R.id.status)
        log = view(R.id.log)
        logScroll = view(R.id.log_scroll)
        talk = view(R.id.talk)

        talk.setOnClickListener { withMic { jarvis.toggle() } }
        view<Button>(R.id.send).setOnClickListener {
            val box = view<EditText>(R.id.typed)
            jarvis.send(box.text.toString())
            box.setText("")
        }
        view<Button>(R.id.new_chat).setOnClickListener {
            jarvis.newConversation()
            log.text = ""
        }
        view<Button>(R.id.overlay).setOnClickListener { startOverlay() }

        val key = view<EditText>(R.id.api_key)
        val model = view<EditText>(R.id.model)
        val lang = view<RadioGroup>(R.id.language)
        val web = view<CheckBox>(R.id.web_search)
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
        view<Button>(R.id.phone_perms).setOnClickListener {
            val missing = listOf(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.SEND_SMS,
            ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) {
                Toast.makeText(this, "Ruxsatlar allaqachon berilgan", Toast.LENGTH_SHORT).show()
            } else {
                requestPermissions(missing.toTypedArray(), 2)
            }
        }
        view<Button>(R.id.save).setOnClickListener {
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
        view<View>(R.id.settings_panel).visibility =
            if (settings.apiKey.isBlank()) View.VISIBLE else View.GONE
        view<Button>(R.id.toggle_settings).setOnClickListener {
            val p = view<View>(R.id.settings_panel)
            p.visibility = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        setUpDuet()
        handleAssist(intent)
    }

    /** Claude Duet mode: the link to the relay. */
    private fun setUpDuet() {
        val url = view<EditText>(R.id.relay_url)
        val key = view<EditText>(R.id.phone_key)
        val toggle = view<Button>(R.id.bridge_toggle)
        val bridgeStatus = view<TextView>(R.id.bridge_status)
        url.setText(settings.relayUrl)
        key.setText(settings.phoneKey)

        fun refresh() {
            toggle.text = if (settings.bridgeOn) "Uzish" else "Ulash"
            bridgeStatus.text = BridgeService.status
        }
        BridgeService.listener = { refresh() }
        refresh()

        toggle.setOnClickListener {
            if (settings.bridgeOn) {
                BridgeService.stop(this)
                refresh()
                return@setOnClickListener
            }
            settings.relayUrl = url.text.toString()
            settings.phoneKey = key.text.toString()
            when {
                !settings.relayUrl.startsWith("https://") ->
                    bridgeStatus.text = "Relay manzili https:// bilan boshlanishi kerak."
                settings.phoneKey.length < 24 ->
                    bridgeStatus.text = "Telefon kaliti kamida 24 belgi bo'lishi kerak."
                !AndroidSettings.canDrawOverlays(this) -> askOverlay()
                else -> withMic(needMic = false) {
                    BridgeService.start(this)
                    refresh()
                }
            }
        }

        view<Button>(R.id.battery).setOnClickListener {
            val pm = getSystemService(PowerManager::class.java)!!
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Batareya cheklovi allaqachon o'chirilgan", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            }
        }

        // Bring the link back if it was on before the app or phone restarted.
        if (settings.bridgeOn && AndroidSettings.canDrawOverlays(this)) BridgeService.start(this)
    }

    private fun askOverlay() {
        Toast.makeText(this, "Jarvis uchun \"boshqa ilovalar ustida ko'rsatish\"ga ruxsat bering", Toast.LENGTH_LONG).show()
        startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    override fun onDestroy() {
        BridgeService.listener = null
        super.onDestroy()
    }

    private fun <T : View> view(id: Int): T = findViewById<T>(id)!!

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
            askOverlay()
            return
        }
        withMic {
            startForegroundService(Intent(this, OverlayService::class.java))
            Toast.makeText(this, "J tugmasi ekranda. Istalgan ilovada bosib gapiring.", Toast.LENGTH_LONG).show()
        }
    }

    private var pendingAction: (() -> Unit)? = null

    /** Runs [action] once the microphone (and on Android 13+, notification) permission is granted. */
    private fun withMic(needMic: Boolean = true, action: () -> Unit) {
        val needed = buildList {
            if (needMic && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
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
        if (requestCode == 2) {
            val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            status.text = if (ok) "Qo'ng'iroq va SMS yoqildi. Har biridan oldin sizning \"ha\"ingizni kutaman."
            else "Ba'zi ruxsatlar berilmadi: qo'ng'iroq yoki SMS ishlamasligi mumkin."
            return
        }
        val action = pendingAction
        pendingAction = null
        val askedMic = Manifest.permission.RECORD_AUDIO in permissions
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!askedMic || mic) action?.invoke() else status.text = "Jarvis ishlashi uchun mikrofon ruxsati kerak."
    }
}
