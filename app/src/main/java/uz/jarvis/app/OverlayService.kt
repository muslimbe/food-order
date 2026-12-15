package uz.jarvis.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/**
 * Keeps a small floating "J" button over every app. Tap it to talk to Jarvis,
 * drag it to move it. Runs as a foreground service so the microphone works
 * while another app is open.
 */
class OverlayService : Service(), VoiceController.Listener {

    private lateinit var wm: WindowManager
    private var bubble: TextView? = null
    private lateinit var params: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (bubble == null && AndroidSettings.canDrawOverlays(this)) addBubble()
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Jarvis", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis tayyor")
            .setContentText("Suzuvchi J tugmasini bosib gapiring.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "To'xtatish", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = (64 * resources.displayMetrics.density).toInt()
        params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 400
        }
        val view = TextView(this).apply {
            text = "J"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_IDLE)
            }
            elevation = 8f
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        view.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                    wm.updateViewLayout(v, params)
                }
                MotionEvent.ACTION_UP -> if (!moved) jarvis.toggle()
            }
            true
        }
        wm.addView(view, params)
        bubble = view
        jarvis.addListener(this)
    }

    override fun onState(state: VoiceController.State, detail: String) {
        val color = when (state) {
            VoiceController.State.IDLE -> COLOR_IDLE
            VoiceController.State.LISTENING -> 0xFFD32F2F.toInt()
            VoiceController.State.THINKING -> 0xFFF9A825.toInt()
            VoiceController.State.SPEAKING -> 0xFF2E7D32.toInt()
        }
        (bubble?.background as? GradientDrawable)?.setColor(color)
    }

    override fun onDestroy() {
        jarvis.removeListener(this)
        bubble?.let { wm.removeView(it) }
        bubble = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "uz.jarvis.app.STOP_OVERLAY"
        private const val CHANNEL = "jarvis"
        private const val NOTIFICATION_ID = 7
        private const val COLOR_IDLE = 0xFF1565C0.toInt()
    }
}
