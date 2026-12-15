package uz.jarvis.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.SmsManager
import uz.jarvis.app.brain.ToolOutcome

/**
 * A call or SMS that Claude prepared. It runs only after the user says "ha":
 * VoiceController checks the user's next words in code, so Claude can never
 * call or send on its own.
 */
class PendingAction(
    /** Spoken to the user, built here from the real contact and text, not by Claude. */
    val question: String,
    /** Told to Claude on the next turn once it ran. */
    val doneNote: String,
    val run: () -> String,
) {
    val createdAt = System.currentTimeMillis()
    fun isFresh() = System.currentTimeMillis() - createdAt < 2 * 60 * 1000
}

class PhoneActions(private val context: Context, private val onPending: (PendingAction) -> Unit) {

    data class Contact(val name: String, val number: String)

    fun prepareCall(target: String): ToolOutcome {
        if (!granted(Manifest.permission.CALL_PHONE)) return noPermission("qo'ng'iroq")
        val contact = resolve(target) ?: return lastError
        onPending(
            PendingAction(
                question = "${contact.name}, ${spell(contact.number)} raqamiga qo'ng'iroq qilaymi? Ha yoki yo'q deng.",
                doneNote = "${contact.name} (${contact.number}) raqamiga qo'ng'iroq qilindi.",
                run = {
                    context.startActivity(
                        Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(contact.number)))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    "${contact.name}ga qo'ng'iroq qilyapman."
                },
            )
        )
        return ToolOutcome(PENDING_NOTE)
    }

    fun prepareSms(target: String, message: String): ToolOutcome {
        if (!granted(Manifest.permission.SEND_SMS)) return noPermission("SMS")
        if (message.isBlank()) return ToolOutcome("Xabar matni bo'sh.", isError = true)
        val contact = resolve(target) ?: return lastError
        onPending(
            PendingAction(
                question = "${contact.name}ga shu SMSni yuboraymi: $message. Ha yoki yo'q deng.",
                doneNote = "${contact.name} (${contact.number}) raqamiga SMS yuborildi: \"$message\".",
                run = {
                    val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)!!
                    else @Suppress("DEPRECATION") SmsManager.getDefault()
                    val parts = sms.divideMessage(message)
                    sms.sendMultipartTextMessage(contact.number, null, parts, null, null)
                    "SMS ${contact.name}ga yuborildi."
                },
            )
        )
        return ToolOutcome(PENDING_NOTE)
    }

    fun findContacts(query: String): ToolOutcome {
        if (!granted(Manifest.permission.READ_CONTACTS)) return noPermission("kontaktlar")
        val found = search(query)
        if (found.isEmpty()) return ToolOutcome("\"$query\" kontaktlarda topilmadi.", isError = true)
        return ToolOutcome(found.take(10).joinToString("; ") { "${it.name}: ${it.number}" })
    }

    private var lastError = ToolOutcome("")

    /** A phone number as is, or exactly one contact number matching the name. */
    private fun resolve(target: String): Contact? {
        val digits = target.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 5 && digits.length >= target.trim().length - 4) {
            return Contact(target.trim(), digits)
        }
        if (!granted(Manifest.permission.READ_CONTACTS)) {
            lastError = noPermission("kontaktlar"); return null
        }
        val found = search(target)
        return when {
            found.isEmpty() -> {
                lastError = ToolOutcome("\"$target\" kontaktlarda topilmadi. Foydalanuvchidan ismni yoki raqamni so'ra.", isError = true)
                null
            }
            found.size > 1 -> {
                lastError = ToolOutcome(
                    "Bir nechta mos kontakt bor, qaysi biri ekanini so'ra va keyin raqamini ber: " +
                        found.take(8).joinToString("; ") { "${it.name}: ${it.number}" },
                    isError = true,
                )
                null
            }
            else -> found.first()
        }
    }

    private fun search(query: String): List<Contact> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val all = mutableListOf<Contact>()
        context.contentResolver.query(
            Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val number = c.getString(1) ?: continue
                all += Contact(name, number)
            }
        }
        val words = q.split(' ').filter { it.isNotBlank() }
        val exact = all.filter { normalize(it.name) == q }
        val matches = exact.ifEmpty { all.filter { c -> val n = normalize(c.name); words.all { n.contains(it) } } }
        // The same number saved twice counts once.
        return matches.distinctBy { it.number.filter(Char::isDigit).takeLast(9) }
    }

    private fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun noPermission(what: String) = ToolOutcome(
        "Jarvis'da $what ruxsati yo'q. Foydalanuvchiga ayt: ilovada Sozlamalar bo'limidagi " +
            "\"Qo'ng'iroq va SMS ruxsatlari\" tugmasini bossin.",
        isError = true,
    )

    /** Reads digits one by one so the user can check the number by ear. */
    private fun spell(number: String) = number.filter { it.isDigit() }.toCharArray().joinToString(" ")

    companion object {
        const val PENDING_NOTE =
            "Hali bajarilmadi. Ilova foydalanuvchidan o'zi tasdiq so'raydi va ism, raqam va matnni o'qib beradi. " +
                "Sen hech narsa qo'shma va tasdiq so'rama."

        private val CYR = mapOf(
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'ғ' to "g'", 'д' to "d", 'е' to "e", 'ё' to "yo",
            'ж' to "j", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'қ' to "q", 'л' to "l", 'м' to "m",
            'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ў' to "o'",
            'ф' to "f", 'х' to "x", 'ҳ' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh", 'ъ' to "",
            'ы' to "i", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        )

        /** Lowercase, Cyrillic to Latin, and only letters and spaces, so "Алишер" matches "alisher". */
        fun normalize(s: String): String = s.lowercase()
            .map { CYR[it] ?: it.toString() }.joinToString("")
            .replace("'", "").replace("ʻ", "").replace("’", "").replace("‘", "")
            .replace('h', 'x') // speech often writes "x" where contacts have "h" and back
            .filter { it.isLetter() || it == ' ' }
            .trim().replace(Regex(" +"), " ")
    }
}
