package uz.jarvis.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import uz.jarvis.app.brain.ToolOutcome
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Claude Duet mode. Keeps a long-poll open to the Jarvis relay, runs the tool
 * calls Claude sends, and posts the results back. Calls and SMS wait for the
 * user's tap on the on-screen Ha / Yo'q card.
 *
 * A small dot stays on screen while it runs: green when connected, red when not.
 * Android only lets an app open other apps from the background while one of
 * its windows is showing, so the dot also keeps "open app" and calls working.
 */
class BridgeService : Service() {

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var worker: Thread? = null
    private var dot: View? = null
    private lateinit var wm: WindowManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Settings(this).bridgeOn = false
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (dot == null && AndroidSettings.canDrawOverlays(this)) addDot()
        if (!running) {
            running = true
            worker = Thread({ loop() }, "jarvis-bridge").also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        dot?.let { runCatching { wm.removeView(it) } }
        dot = null
        setStatus(false, "Claude Duet ulanishi o'chiq.")
        super.onDestroy()
    }

    private fun loop() {
        val settings = Settings(this)
        var pending: PendingAction? = null
        val actions = AndroidDeviceActions(this, PhoneActions(this) { pending = it })
        var backoff = 2_000L

        while (running) {
            val base = settings.relayUrl
            val key = settings.phoneKey
            if (!base.startsWith("https://") || key.isBlank()) {
                setStatus(false, "Relay manzili (https://...) va telefon kalitini kiriting.")
                sleep(5_000); continue
            }
            try {
                val job = poll(base, key)
                setStatus(true, "Claude Duet bilan ulangan.")
                backoff = 2_000L
                if (job == null) continue
                val id = job.getString("id")
                val tool = job.getString("tool")
                val args = toMap(job.optJSONObject("args") ?: JSONObject())

                pending = null
                var outcome = try {
                    actions.execute(tool, args)
                } catch (e: Exception) {
                    ToolOutcome("Xato: ${e.message}", isError = true)
                }
                pending?.let { p ->
                    outcome = when (ConfirmOverlay.ask(this, p.question, CONFIRM_MS)) {
                        true -> try {
                            ToolOutcome(p.run())
                        } catch (e: Exception) {
                            ToolOutcome("Bajarib bo'lmadi: ${e.message}", isError = true)
                        }
                        false -> ToolOutcome(
                            if (AndroidSettings.canDrawOverlays(this)) "Foydalanuvchi telefonda Yo'q ni bosdi. Hech narsa qilinmadi."
                            else "Telefonda tasdiq oynasini ko'rsatishga ruxsat yo'q, shuning uchun hech narsa qilinmadi.",
                        )
                        null -> ToolOutcome("Foydalanuvchi telefonda vaqtida javob bermadi. Hech narsa qilinmadi.")
                    }
                    pending = null
                }
                postResult(base, key, id, outcome)
            } catch (e: UnauthorizedException) {
                setStatus(false, "Telefon kaliti relay'dagi JARVIS_PHONE_KEY bilan mos emas.")
                sleep(15_000)
            } catch (e: Exception) {
                if (!running) break
                setStatus(false, "Relay'ga ulanib bo'lmadi, qayta urinyapman...")
                sleep(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    private class UnauthorizedException : Exception()

    /** Waits up to ~25 s for a job. null means nothing to do yet. */
    private fun poll(base: String, key: String): JSONObject? {
        val c = (URL("$base/phone/poll").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 70_000 // a sleeping free server can take a while to wake up
            setRequestProperty("Authorization", "Bearer $key")
        }
        try {
            return when (c.responseCode) {
                200 -> JSONObject(c.inputStream.bufferedReader().readText())
                204 -> null
                401 -> throw UnauthorizedException()
                else -> throw RuntimeException("HTTP ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun postResult(base: String, key: String, id: String, outcome: ToolOutcome) {
        val body = JSONObject().put("id", id).put("text", outcome.text).put("isError", outcome.isError).toString()
        val c = (URL("$base/phone/result").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            c.outputStream.use { it.write(body.toByteArray()) }
            c.responseCode
        } finally {
            c.disconnect()
        }
    }

    private fun toMap(o: JSONObject): Map<String, Any?> =
        o.keys().asSequence().associateWith { k ->
            when (val v = o.get(k)) {
                JSONObject.NULL -> null
                is JSONObject -> toMap(v)
                is JSONArray -> (0 until v.length()).map { v.get(it) }
                else -> v
            }
        }

    private fun sleep(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) {}
    }

    private fun setStatus(connected: Boolean, text: String) {
        main.post {
            status = text
            isConnected = connected
            (dot?.background as? GradientDrawable)?.setColor(if (connected) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
            listener?.invoke(text)
        }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Jarvis: Claude Duet", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 3, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Jarvis Claude Duet bilan ishlayapti")
            .setContentText("Claude telefoningizda amallarni bajara oladi.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "O'chirish", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addDot() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = (22 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 8; y = 300 }
        val v = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFC62828.toInt()) }
            alpha = 0.85f
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX - (e.rawX - downX).toInt() // gravity END: x grows to the left
                    params.y = startY + (e.rawY - downY).toInt()
                    wm.updateViewLayout(view, params)
                }
                MotionEvent.ACTION_UP -> if (abs(e.rawX - downX) < 12 && abs(e.rawY - downY) < 12) {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            true
        }
        wm.addView(v, params)
        dot = v
    }

    companion object {
        const val ACTION_STOP = "uz.jarvis.app.STOP_BRIDGE"
        private const val CHANNEL = "jarvis-bridge"
        private const val NOTIFICATION_ID = 8
        private const val CONFIRM_MS = 45_000L

        /** Read on the main thread by MainActivity. */
        var status: String = "Claude Duet ulanishi o'chiq."
            private set
        var isConnected = false
            private set
        var listener: ((String) -> Unit)? = null

        fun start(context: Context) {
            Settings(context).bridgeOn = true
            context.startForegroundService(Intent(context, BridgeService::class.java))
        }

        fun stop(context: Context) {
            Settings(context).bridgeOn = false
            context.stopService(Intent(context, BridgeService::class.java))
        }
    }
}
