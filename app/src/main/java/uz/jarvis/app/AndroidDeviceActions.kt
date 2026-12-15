package uz.jarvis.app

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import uz.jarvis.app.brain.DeviceActions
import uz.jarvis.app.brain.ToolOutcome

/** Runs the phone actions that Claude asks for. Each one only opens or sets something on this phone. */
class AndroidDeviceActions(
    private val context: Context,
    private val phone: PhoneActions,
) : DeviceActions {

    override fun execute(name: String, input: Map<String, Any?>): ToolOutcome = when (name) {
        "open_app" -> openApp(input.str("app_name"))
        "set_alarm" -> start(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, input.int("hour"))
                .putExtra(AlarmClock.EXTRA_MINUTES, input.int("minute"))
                .putExtra(AlarmClock.EXTRA_MESSAGE, input.str("label"))
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            "Budilnik %02d:%02d ga qo'yildi.".format(input.int("hour"), input.int("minute")),
        )
        "set_timer" -> start(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, input.int("seconds"))
                .putExtra(AlarmClock.EXTRA_MESSAGE, input.str("label"))
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            "Taymer ${input.int("seconds")} soniyaga qo'yildi.",
        )
        "open_url" -> openUrl(input.str("url"))
        "web_search_in_browser" -> {
            val q = input.str("query")
            val search = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)
            if (canHandle(search)) start(search, "Qidiruv ochildi.")
            else openUrl("https://www.google.com/search?q=" + Uri.encode(q))
        }
        "dial_number" -> start(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(input.str("phone_number")))),
            "Raqam teruvchida ochildi; qo'ng'iroqni foydalanuvchi o'zi bosadi.",
        )
        "find_contact" -> phone.findContacts(input.str("name"))
        "call_contact" -> phone.prepareCall(input.str("contact"))
        "send_sms" -> phone.prepareSms(input.str("contact"), input.str("message"))
        "flashlight" -> flashlight(input["on"] == true)
        "get_battery" -> battery()
        "set_volume" -> volume(input.int("percent"))
        else -> ToolOutcome("Noma'lum vosita: $name", isError = true)
    }

    private fun openApp(query: String): ToolOutcome {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val q = query.trim().lowercase()
        val match = apps.firstOrNull { it.first.lowercase() == q }
            ?: apps.firstOrNull { it.first.lowercase().contains(q) }
            ?: apps.firstOrNull { q.contains(it.first.lowercase()) && it.first.length > 2 }
            ?: return ToolOutcome(
                "\"$query\" topilmadi. O'rnatilgan ilovalar: " +
                    apps.map { it.first }.distinct().sorted().joinToString(", "),
                isError = true,
            )
        val intent = pm.getLaunchIntentForPackage(match.second)
            ?: return ToolOutcome("${match.first} ochilmaydi.", isError = true)
        return start(intent, "${match.first} ochildi.")
    }

    private fun openUrl(url: String): ToolOutcome {
        val uri = Uri.parse(url.trim())
        if (uri.scheme != "http" && uri.scheme != "https") {
            return ToolOutcome("Faqat http yoki https manzillar ochiladi.", isError = true)
        }
        return start(Intent(Intent.ACTION_VIEW, uri), "Sahifa ochildi.")
    }

    private fun flashlight(on: Boolean): ToolOutcome {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ToolOutcome("Bu telefonda fonar yo'q.", isError = true)
        cm.setTorchMode(id, on)
        return ToolOutcome(if (on) "Fonar yoqildi." else "Fonar o'chirildi.")
    }

    private fun battery(): ToolOutcome {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return ToolOutcome("Batareya $pct%, ${if (bm.isCharging) "zaryadlanmoqda" else "zaryadlanmayapti"}.")
    }

    private fun volume(percent: Int): ToolOutcome {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (percent.coerceIn(0, 100) * max) / 100, 0)
        return ToolOutcome("Ovoz $percent% ga o'rnatildi.")
    }

    private fun canHandle(intent: Intent) =
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()

    private fun start(intent: Intent, ok: String): ToolOutcome = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ToolOutcome(ok)
    } catch (e: Exception) {
        ToolOutcome("Ochib bo'lmadi: ${e.message}", isError = true)
    }

    private fun Map<String, Any?>.str(key: String) = this[key]?.toString() ?: ""
    private fun Map<String, Any?>.int(key: String) = (this[key] as? Number)?.toInt() ?: this[key]?.toString()?.toIntOrNull() ?: 0
}
