package uz.jarvis.app

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A card over every app with "Ha" and "Yo'q". Used when Claude (through
 * Claude Duet) asks for a call or SMS: only the user's own tap on this phone
 * lets it run. Claude cannot press these buttons.
 */
object ConfirmOverlay {
    private val main = Handler(Looper.getMainLooper())

    /** Blocks the calling (background) thread. true = Ha, false = Yo'q, null = no answer in time. */
    fun ask(context: Context, text: String, timeoutMs: Long): Boolean? {
        if (!AndroidSettings.canDrawOverlays(context)) return false
        val latch = CountDownLatch(1)
        var answer: Boolean? = null
        var shown: View? = null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        main.post {
            val pad = (20 * context.resources.displayMetrics.density).toInt()
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply {
                    cornerRadius = 24f
                    setColor(0xFFFFFFFF.toInt())
                }
                elevation = 16f
            }
            card.addView(TextView(context).apply {
                this.text = "Jarvis"
                textSize = 14f
                setTextColor(0xFF1565C0.toInt())
            })
            card.addView(TextView(context).apply {
                this.text = text
                textSize = 20f
                setTextColor(0xFF111111.toInt())
                setPadding(0, pad / 2, 0, pad)
            })
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            fun button(label: String, color: Int, value: Boolean) = Button(context).apply {
                this.text = label
                textSize = 18f
                setTextColor(0xFFFFFFFF.toInt())
                background = GradientDrawable().apply { cornerRadius = 16f; setColor(color) }
                setOnClickListener {
                    if (answer == null) {
                        answer = value
                        runCatching { wm.removeView(card) }
                        latch.countDown()
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = pad / 4; marginEnd = pad / 4
            }
            row.addView(button("Yo'q", 0xFFC62828.toInt(), false), lp)
            row.addView(button("Ha", 0xFF2E7D32.toInt(), true), lp)
            card.addView(row)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.CENTER
                dimAmount = 0.5f
                horizontalMargin = 0.04f
            }
            wm.addView(card, params)
            shown = card
            vibrate(context)
        }

        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        if (answer == null) main.post { shown?.let { runCatching { wm.removeView(it) } } }
        return answer
    }

    private fun vibrate(context: Context) {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        v.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
