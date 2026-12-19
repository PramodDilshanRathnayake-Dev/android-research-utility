package dev.axresearch.core.report

import java.io.File
import java.io.RandomAccessFile

/** Appends section rows to a daily report file, keeping it valid HTML (footer rewritten after every append). */
object ReportFile {
    fun append(f: File, date: String, rowsHtml: String, filterOn: Boolean = true) {
        val footer = DailyHtml.FOOTER.toByteArray(Charsets.UTF_8)
        if (!f.exists() || f.length() == 0L) f.writeBytes(DailyHtml.header(date, filterOn).toByteArray(Charsets.UTF_8) + footer)
        RandomAccessFile(f, "rw").use { raf ->
            var pos = raf.length()
            if (pos >= footer.size) {
                val tail = ByteArray(footer.size)
                raf.seek(pos - footer.size)
                raf.readFully(tail)
                if (tail.contentEquals(footer)) pos -= footer.size
            }
            raf.seek(pos)
            raf.write(rowsHtml.toByteArray(Charsets.UTF_8))
            raf.write(footer)
            raf.setLength(raf.filePointer)
            raf.fd.sync()
        }
    }
}
