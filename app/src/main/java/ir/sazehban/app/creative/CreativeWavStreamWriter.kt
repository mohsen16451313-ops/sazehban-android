package ir.sazehban.app.creative

import java.io.File
import java.io.RandomAccessFile

/**
 * Writes PCM16 WAV incrementally so long recordings do not need a second full-size
 * in-memory copy. The output is finalized only after [finish] patches RIFF lengths.
 */
class CreativeWavStreamWriter(
    output: File,
    private val sampleRate: Int,
    private val channels: Int
) : AutoCloseable {
    private val outputFile = output
    private val file: RandomAccessFile
    private var dataBytes = 0L
    private var finished = false

    init {
        require(sampleRate in 8_000..192_000) { "نرخ نمونه‌برداری WAV معتبر نیست." }
        require(channels in 1..2) { "تعداد کانال WAV باید یک یا دو باشد." }
        output.parentFile?.let { require(it.exists() || it.mkdirs()) { "ساخت پوشه خروجی ممکن نیست." } }
        file = RandomAccessFile(output, "rw")
        file.setLength(0L)
        writeHeader(0L)
    }

    @Synchronized
    fun append(pcm16Le: ByteArray, offset: Int = 0, length: Int = pcm16Le.size) {
        check(!finished) { "فایل WAV قبلاً نهایی شده است." }
        require(offset >= 0 && length >= 0 && offset <= pcm16Le.size - length)
        require(length % (channels * 2) == 0) { "بخش PCM باید شامل نمونه کامل همه کانال‌ها باشد." }
        require(dataBytes + length <= MAX_DATA_BYTES) { "حجم WAV از محدودیت RIFF/WAV بیشتر است." }
        file.seek(HEADER_SIZE + dataBytes)
        file.write(pcm16Le, offset, length)
        dataBytes += length
    }

    @Synchronized
    fun finish(): File {
        check(!finished) { "فایل WAV قبلاً نهایی شده است." }
        file.seek(0L)
        writeHeader(dataBytes)
        file.fd.sync()
        file.close()
        finished = true
        return outputFile
    }

    override fun close() {
        if (!finished) {
            try { file.close() } finally { finished = true; outputFile.delete() }
        }
    }

    private fun writeHeader(payloadBytes: Long) {
        file.writeBytes("RIFF")
        writeLe32(36L + payloadBytes)
        file.writeBytes("WAVE")
        file.writeBytes("fmt ")
        writeLe32(16L)
        writeLe16(1)
        writeLe16(channels)
        writeLe32(sampleRate.toLong())
        writeLe32(sampleRate.toLong() * channels * 2L)
        writeLe16(channels * 2)
        writeLe16(16)
        file.writeBytes("data")
        writeLe32(payloadBytes)
    }

    private fun writeLe16(value: Int) { file.write(value and 0xff); file.write((value ushr 8) and 0xff) }
    private fun writeLe32(value: Long) { file.writeInt(Integer.reverseBytes(value.toInt())) }

    companion object {
        private const val HEADER_SIZE = 44L
        private const val MAX_DATA_BYTES = 0xFFFF_FFFFL - 36L
    }
}
