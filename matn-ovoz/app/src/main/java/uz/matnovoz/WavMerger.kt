package uz.matnovoz

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Joins WAV files that share one format into a single WAV stream. */
object WavMerger {

    private class Part(val file: File, val fmt: ByteArray, val dataOffset: Long, val dataLength: Long)

    @Throws(IOException::class)
    fun merge(files: List<File>, out: OutputStream) {
        if (files.isEmpty()) throw IOException("Audio bo'laklari yo'q")
        val parts = files.map { read(it) }
        val fmt = parts.first().fmt
        for (p in parts) {
            if (!p.fmt.copyOf(16).contentEquals(fmt.copyOf(16))) {
                throw IOException("Audio bo'laklari formati har xil")
            }
        }
        val dataTotal = parts.sumOf { it.dataLength }
        val riffSize = 4 + (8 + fmt.size) + (8 + dataTotal)
        if (riffSize > 0xFFFFFFFFL) throw IOException("Audio juda katta")

        val header = ByteBuffer.allocate(12 + 8 + fmt.size + 8).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(riffSize.toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(fmt.size)
        header.put(fmt)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataTotal.toInt())
        out.write(header.array())

        val buffer = ByteArray(64 * 1024)
        for (p in parts) {
            RandomAccessFile(p.file, "r").use { raf ->
                raf.seek(p.dataOffset)
                var left = p.dataLength
                while (left > 0) {
                    val n = raf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    left -= n
                }
            }
        }
        out.flush()
    }

    private fun read(file: File): Part {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val head = ByteArray(12)
            raf.readFully(head)
            val tag = String(head, 0, 4, Charsets.US_ASCII)
            val wave = String(head, 8, 4, Charsets.US_ASCII)
            if (tag != "RIFF" || wave != "WAVE") throw IOException("WAV fayl emas: ${file.name}")
            var pos = 12L
            var fmt: ByteArray? = null
            val chunkHead = ByteArray(8)
            while (pos + 8 <= length) {
                raf.seek(pos)
                raf.readFully(chunkHead)
                val id = String(chunkHead, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHead, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val bodyStart = pos + 8
                val available = length - bodyStart
                when (id) {
                    "fmt " -> {
                        val bytes = ByteArray(minOf(size, available).toInt())
                        raf.readFully(bytes)
                        fmt = bytes
                    }
                    "data" -> {
                        // Some engines write 0 or a too-large size while streaming.
                        val dataLen = if (size == 0L || size > available) available else size
                        val f = fmt ?: throw IOException("fmt bo'lagi topilmadi: ${file.name}")
                        return Part(file, f, bodyStart, dataLen)
                    }
                }
                pos = bodyStart + size + (size and 1L)
            }
            throw IOException("data bo'lagi topilmadi: ${file.name}")
        }
    }
}
