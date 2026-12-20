package uz.matnovoz

/** A piece of the text with its place in the original string. */
data class Chunk(val text: String, val start: Int, val end: Int)

/**
 * Splits text into sentence-sized chunks. Small chunks let playback pause and resume
 * at a sentence, and keep each piece under the engine's input limit.
 */
object TextChunker {

    private val sentenceEnds = setOf('.', '!', '?', '…', ';', '\n')

    /**
     * @param maxLen hard limit for one chunk.
     * @param targetLen sentences shorter than this are joined until a chunk reaches it.
     */
    fun split(text: String, maxLen: Int, targetLen: Int): List<Chunk> {
        val sentences = sentences(text).flatMap { splitLong(text, it, maxLen) }
        val result = mutableListOf<Chunk>()
        var curStart = -1
        var curEnd = -1
        for (range in sentences) {
            if (curStart < 0) {
                curStart = range.first
                curEnd = range.last + 1
                continue
            }
            val joinedLen = range.last + 1 - curStart
            if (curEnd - curStart < targetLen && joinedLen <= maxLen) {
                curEnd = range.last + 1
            } else {
                add(result, text, curStart, curEnd)
                curStart = range.first
                curEnd = range.last + 1
            }
        }
        if (curStart >= 0) add(result, text, curStart, curEnd)
        return result
    }

    private fun add(out: MutableList<Chunk>, text: String, start: Int, end: Int) {
        var s = start
        var e = end
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (e > s) out.add(Chunk(text.substring(s, e), s, e))
    }

    /** Sentence ranges (inclusive), with surrounding whitespace trimmed, blanks dropped. */
    private fun sentences(text: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val atEnd = c in sentenceEnds &&
                (c == '\n' || i + 1 >= text.length || text[i + 1].isWhitespace() || text[i + 1] == '"' || text[i + 1] == '»')
            if (atEnd) {
                // Keep runs like "?!" or "..." together.
                var j = i
                while (j + 1 < text.length && text[j + 1] in sentenceEnds && text[j + 1] != '\n') j++
                trimmed(text, start, j + 1)?.let { out.add(it) }
                start = j + 1
                i = j + 1
            } else {
                i++
            }
        }
        trimmed(text, start, text.length)?.let { out.add(it) }
        return out
    }

    private fun trimmed(text: String, start: Int, end: Int): IntRange? {
        var s = start
        var e = end
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        return if (e > s) s until e else null
    }

    /** Cuts a sentence longer than maxLen at a comma or space. */
    private fun splitLong(text: String, range: IntRange, maxLen: Int): List<IntRange> {
        if (range.last - range.first + 1 <= maxLen) return listOf(range)
        val out = mutableListOf<IntRange>()
        var start = range.first
        val end = range.last + 1
        while (end - start > maxLen) {
            val limit = start + maxLen
            var cut = -1
            for (k in limit - 1 downTo start + maxLen / 2) {
                if (text[k] == ',' || text[k] == ':') { cut = k + 1; break }
            }
            if (cut < 0) {
                for (k in limit - 1 downTo start + 1) {
                    if (text[k].isWhitespace()) { cut = k; break }
                }
            }
            if (cut <= start) cut = limit
            trimmed(text, start, cut)?.let { out.add(it) }
            start = cut
        }
        trimmed(text, start, end)?.let { out.add(it) }
        return out
    }
}
