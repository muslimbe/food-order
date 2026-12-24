package uz.matnovoz

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import uz.matnovoz.engine.GapiringEngine
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val vm: SpeechViewModel by viewModels()

    private lateinit var input: TextInputEditText
    private lateinit var playButton: MaterialButton
    private lateinit var stopButton: MaterialButton
    private lateinit var saveButton: MaterialButton
    private lateinit var progressText: TextView
    private lateinit var rateValue: TextView
    private lateinit var pitchValue: TextView
    private lateinit var rateSlider: Slider
    private lateinit var pitchSlider: Slider
    private lateinit var engineSpinner: Spinner
    private lateinit var voiceSpinner: Spinner
    private lateinit var uzbekNote: TextView
    private lateinit var problemPanel: View
    private lateinit var problemText: TextView
    private lateinit var credit: TextView

    private var engineIds: List<String> = emptyList()
    private var voiceIds: List<String> = emptyList()
    private var fillingSpinners = false

    private val createAudioFile =
        registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
            if (uri != null) vm.saveToUri(uri, currentText())
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        input = findViewById(R.id.input)
        playButton = findViewById(R.id.play)
        stopButton = findViewById(R.id.stop)
        saveButton = findViewById(R.id.save)
        progressText = findViewById(R.id.progress)
        rateValue = findViewById(R.id.rate_value)
        pitchValue = findViewById(R.id.pitch_value)
        rateSlider = findViewById(R.id.rate)
        pitchSlider = findViewById(R.id.pitch)
        engineSpinner = findViewById(R.id.engine)
        voiceSpinner = findViewById(R.id.voice)
        uzbekNote = findViewById(R.id.uzbek_note)
        problemPanel = findViewById(R.id.engine_problem)
        problemText = findViewById(R.id.engine_problem_text)
        credit = findViewById(R.id.credit)
        credit.text = GapiringEngine.CREDIT

        if (savedInstanceState == null) input.setText(vm.savedText)

        setupButtons()
        setupSliders()
        setupSpinners()
        observe()

        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.onScreenResumed()
    }

    override fun onStop() {
        super.onStop()
        vm.saveText(currentText())
    }

    private fun currentText(): String = input.text?.toString() ?: ""

    /** Text shared from another app, or chosen with "Matn Ovoz" in a text selection menu. */
    private fun handleIntent(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            else -> null
        }?.toString()?.trim()
        if (text.isNullOrEmpty()) return
        vm.stop()
        input.setText(text)
        vm.playWhenReady(text)
    }

    private fun setupButtons() {
        playButton.setOnClickListener {
            when (vm.state.value) {
                SpeechViewModel.State.PLAYING -> vm.pause()
                SpeechViewModel.State.SAVING -> Unit
                else -> vm.play(currentText())
            }
        }
        stopButton.setOnClickListener { vm.stop() }
        findViewById<MaterialButton>(R.id.paste).setOnClickListener { paste() }
        findViewById<MaterialButton>(R.id.clear).setOnClickListener {
            vm.stop()
            input.setText("")
        }
        saveButton.setOnClickListener {
            if (currentText().isBlank()) {
                toast(getString(R.string.empty_text))
            } else {
                createAudioFile.launch("matn-ovoz.wav")
            }
        }
        findViewById<MaterialButton>(R.id.install_data).setOnClickListener {
            open(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        }
        findViewById<MaterialButton>(R.id.tts_settings).setOnClickListener { openTtsSettings() }
        findViewById<MaterialButton>(R.id.problem_tts_settings).setOnClickListener { openTtsSettings() }
        findViewById<MaterialButton>(R.id.retry_engine).setOnClickListener { vm.retryEngine() }
        findViewById<MaterialButton>(R.id.install_google_tts).setOnClickListener {
            openStore("market://details?id=$GOOGLE_TTS", "https://play.google.com/store/apps/details?id=$GOOGLE_TTS")
        }
        findViewById<MaterialButton>(R.id.search_engines).setOnClickListener {
            openStore("market://search?q=text%20to%20speech&c=apps", "https://play.google.com/store/search?q=text%20to%20speech&c=apps")
        }
    }

    private fun openTtsSettings() {
        open(Intent("com.android.settings.TTS_SETTINGS"))
    }

    /** Opens the Play Store app, or the store's web page when the app is missing. */
    private fun openStore(marketUri: String, webUrl: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(marketUri)))
        } catch (e: ActivityNotFoundException) {
            open(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
        }
    }

    private fun paste() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(this)?.toString()
        } else {
            null
        }
        if (text.isNullOrBlank()) {
            toast(getString(R.string.clipboard_empty))
            return
        }
        vm.stop()
        input.setText(text)
        input.setSelection(input.text?.length ?: 0)
    }

    private fun setupSliders() {
        rateSlider.value = snap(vm.rate, rateSlider)
        pitchSlider.value = snap(vm.pitch, pitchSlider)
        showValue(rateValue, rateSlider.value)
        showValue(pitchValue, pitchSlider.value)

        rateSlider.addOnChangeListener { _, value, _ -> showValue(rateValue, value) }
        pitchSlider.addOnChangeListener { _, value, _ -> showValue(pitchValue, value) }
        rateSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) = vm.updateRate(slider.value)
        })
        pitchSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) = vm.updatePitch(slider.value)
        })
        findViewById<MaterialButton>(R.id.reset).setOnClickListener {
            rateSlider.value = 1.0f
            pitchSlider.value = 1.0f
            vm.updateRate(1.0f)
            vm.updatePitch(1.0f)
        }
    }

    /** Puts a saved value on the slider's step grid, so Slider accepts it. */
    private fun snap(value: Float, slider: Slider): Float {
        val from = slider.valueFrom
        val step = slider.stepSize
        val clamped = value.coerceIn(from, slider.valueTo)
        val steps = Math.round((clamped - from) / step)
        return BigDecimal((from + steps * step).toDouble())
            .setScale(2, RoundingMode.HALF_UP)
            .toFloat()
    }

    private fun showValue(view: TextView, value: Float) {
        view.text = String.format(Locale.US, "%.2f×", value)
    }

    private fun setupSpinners() {
        engineSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (fillingSpinners) return
                engineIds.getOrNull(position)?.let { vm.selectEngine(it) }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        voiceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (fillingSpinners) return
                voiceIds.getOrNull(position)?.let { vm.selectVoice(it) }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun observe() {
        vm.state.observe(this) { state ->
            when (state) {
                SpeechViewModel.State.PLAYING -> {
                    playButton.setText(R.string.pause)
                    playButton.setIconResource(R.drawable.ic_pause)
                }
                SpeechViewModel.State.PAUSED -> {
                    playButton.setText(R.string.resume)
                    playButton.setIconResource(R.drawable.ic_play)
                }
                else -> {
                    playButton.setText(R.string.play)
                    playButton.setIconResource(R.drawable.ic_play)
                }
            }
            val saving = state == SpeechViewModel.State.SAVING
            playButton.isEnabled = !saving
            saveButton.isEnabled = !saving
            engineSpinner.isEnabled = !saving
            voiceSpinner.isEnabled = !saving
            updateProgress()
        }
        vm.progress.observe(this) { updateProgress() }
        vm.ready.observe(this) { updateProgress() }
        vm.loadingModel.observe(this) { updateProgress() }
        vm.selectedEngine.observe(this) { id ->
            credit.visibility = if (id == GapiringEngine.ID) View.VISIBLE else View.GONE
        }
        vm.engines.observe(this) { fillEngines() }
        vm.selectedEngine.observe(this) { fillEngines() }
        vm.voices.observe(this) { fillVoices() }
        vm.selectedVoice.observe(this) { fillVoices() }
        vm.message.observe(this) { shot -> shot.take()?.let { toast(it) } }
        vm.engineProblem.observe(this) { problem ->
            problemPanel.visibility = if (problem == null) View.GONE else View.VISIBLE
            problemText.setText(
                when (problem) {
                    EngineProblem.NO_ENGINE -> R.string.problem_no_engine
                    EngineProblem.INIT_FAILED -> R.string.problem_init_failed
                    EngineProblem.MODEL_FAILED -> R.string.problem_model_failed
                    EngineProblem.TIMEOUT, null -> R.string.problem_timeout
                }
            )
            fillVoices()
            updateProgress()
        }
    }

    private fun updateProgress() {
        when (vm.engineProblem.value) {
            EngineProblem.NO_ENGINE -> { progressText.setText(R.string.engine_missing_short); return }
            EngineProblem.INIT_FAILED, EngineProblem.TIMEOUT, EngineProblem.MODEL_FAILED -> {
                progressText.setText(R.string.engine_failed_short)
                return
            }
            null -> Unit
        }
        if (vm.ready.value != true) {
            progressText.setText(
                if (vm.loadingModel.value == true) R.string.model_loading else R.string.engine_loading
            )
            return
        }
        val p = vm.progress.value
        progressText.text = when {
            p == null -> getString(R.string.idle)
            vm.state.value == SpeechViewModel.State.SAVING -> getString(R.string.saving, p.first, p.second)
            vm.state.value == SpeechViewModel.State.PAUSED -> getString(R.string.paused_at, p.first, p.second)
            else -> getString(R.string.reading, p.first, p.second)
        }
    }

    private fun fillEngines() {
        val engines = vm.engines.value.orEmpty()
        engineIds = engines.map { it.id }
        fillingSpinners = true
        engineSpinner.adapter = adapter(engines.map { it.label })
        val index = engineIds.indexOf(vm.selectedEngine.value)
        if (index >= 0) engineSpinner.setSelection(index, false)
        engineSpinner.post { fillingSpinners = false }
    }

    private fun fillVoices() {
        val voices = vm.voices.value.orEmpty()
        voiceIds = voices.map { it.id }
        fillingSpinners = true
        voiceSpinner.adapter = adapter(
            if (voices.isEmpty()) listOf(getString(R.string.no_voices)) else voices.map { it.label }
        )
        val index = voiceIds.indexOf(vm.selectedVoice.value)
        if (index >= 0) voiceSpinner.setSelection(index, false)
        voiceSpinner.post { fillingSpinners = false }

        val hasUzbek = voices.any { it.isUzbek }
        uzbekNote.visibility = if (vm.ready.value == true && !hasUzbek) View.VISIBLE else View.GONE
    }

    private fun adapter(items: List<String>) =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.cannot_open))
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val GOOGLE_TTS = "com.google.android.tts"
    }
}
