package uz.jarvis.app

/** Decides, in code, whether the user's words are a clear yes or no. */
object Confirm {
    private val YES = setOf(
        "ha", "xa", "haa", "xaa", "albatta", "mayli", "xop", "hop", "xo'p", "ho'p", "bo'pti", "bopti",
        "yes", "yeah", "yep", "ok", "okay", "okey", "da", "да", "конечно", "ок", "ага", "ҳа",
    )
    private val NO = listOf(
        "yo'q", "yoq", "yo‘q", "yo`q", "kerak emas", "bekor", "to'xta", "toxta", "no", "cancel", "stop",
        "нет", "не надо", "отмена", "йўқ",
    )

    private fun clean(text: String) = text.lowercase()
        .replace(Regex("[.,!?;:\"]"), " ")
        .trim().replace(Regex(" +"), " ")

    fun isNo(text: String): Boolean {
        val t = clean(text)
        return NO.any { t == it || t.startsWith("$it ") || t.contains(" $it") }
    }

    /** True only when the reply starts with a yes word and has no no-word in it. */
    fun isYes(text: String): Boolean {
        val t = clean(text)
        if (t.isEmpty() || isNo(t)) return false
        return t.split(' ').first() in YES
    }
}
