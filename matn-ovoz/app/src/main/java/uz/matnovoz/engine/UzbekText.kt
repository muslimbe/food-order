package uz.matnovoz.engine

/**
 * Prepares text for Gapiring on the phone. The Android library reads text as written
 * and has no text normaliser, so digits are turned into Uzbek words here.
 */
object UzbekText {

    private val ones = arrayOf("nol", "bir", "ikki", "uch", "to'rt", "besh", "olti", "yetti", "sakkiz", "to'qqiz")
    private val tens = arrayOf("", "o'n", "yigirma", "o'ttiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "to'qson")
    private val scales = arrayOf("", "ming", "million", "milliard", "trillion")

    private val apostrophes = Regex("[ʻʼ‘’`´]")
    private val groupedNumber = Regex("(?<=\\d) (?=\\d{3}(?!\\d))")
    private val time = Regex("\\b(\\d{1,2}):(\\d{2})\\b")
    private val percent = Regex("(\\d+(?:[.,]\\d+)?)\\s?%")
    private val ordinal = Regex("\\b(\\d+)-(?=\\p{L})")
    private val decimal = Regex("\\b(\\d+)[.,](\\d+)\\b")
    private val integer = Regex("\\d+")

    fun prepare(text: String): String {
        var s = apostrophes.replace(text, "'")
        // "1 250 000" -> "1250000"
        while (groupedNumber.containsMatchIn(s)) s = groupedNumber.replace(s, "")
        s = time.replace(s) { m ->
            val h = m.groupValues[1].toLong()
            val min = m.groupValues[2].toLong()
            if (h > 24 || min > 59) m.value
            else if (min == 0L) "${number(h)} nol nol" else "${number(h)} ${number(min)}"
        }
        s = percent.replace(s) { m -> "${decimalWords(m.groupValues[1])} foiz" }
        s = ordinal.replace(s) { m -> ordinalWords(m.groupValues[1]) + " " }
        s = decimal.replace(s) { m -> decimalWords(m.value) }
        s = integer.replace(s) { m -> digitsWords(m.value) }
        return s
    }

    /** 1250000 -> "bir million ikki yuz ellik ming". */
    fun number(n: Long): String {
        if (n == 0L) return ones[0]
        val parts = mutableListOf<String>()
        var rest = n
        var scale = 0
        while (rest > 0 && scale < scales.size) {
            val group = (rest % 1000).toInt()
            if (group > 0) {
                val words = hundreds(group)
                val scaleWord = scales[scale]
                parts.add(
                    when {
                        scaleWord.isEmpty() -> words
                        // "ming", not "bir ming", at the start of the number
                        group == 1 && scale == 1 && rest < 1000 -> scaleWord
                        else -> "$words $scaleWord"
                    }
                )
            }
            rest /= 1000
            scale++
        }
        return parts.reversed().joinToString(" ")
    }

    private fun hundreds(n: Int): String {
        val out = mutableListOf<String>()
        val h = n / 100
        val t = (n % 100) / 10
        val o = n % 10
        if (h > 0) out.add(if (h == 1) "yuz" else "${ones[h]} yuz")
        if (t > 0) out.add(tens[t])
        if (o > 0) out.add(ones[o])
        return out.joinToString(" ")
    }

    /** 25 -> "yigirma beshinchi". */
    fun ordinalWords(digits: String): String {
        val words = digitsWords(digits)
        val last = words.last()
        return if (last in "aeiouAEIOU") words + "nchi" else words + "inchi"
    }

    private fun decimalWords(value: String): String {
        val parts = value.split('.', ',')
        if (parts.size != 2) return digitsWords(value)
        return "${digitsWords(parts[0])} butun ${digitsWords(parts[1])}"
    }

    /** Long numbers such as phone or card numbers are read digit by digit. */
    private fun digitsWords(digits: String): String {
        if (digits.length > 15) return digits.map { ones[it - '0'] }.joinToString(" ")
        // Leading zeros ("007") are read as digits.
        if (digits.length > 1 && digits.startsWith("0")) return digits.map { ones[it - '0'] }.joinToString(" ")
        return number(digits.toLong())
    }
}
