package dev.axresearch.core.report

import java.io.File
import java.io.RandomAccessFile

/** Appends section rows to a daily report file, keeping it valid HTML (footer rewritten after every append). */
object ReportFile {
    /** Rewrites a file made by an older build so its stylesheet and row classes match the current report look. */
    private fun upgradeIfStale(f: File) {
        // plain read(): InputStream.readNBytes is Java 11 and missing on Android 10 (API 29)
        val head = f.inputStream().use { ins -> val buf = ByteArray(4096); val n = ins.read(buf); if (n > 0) String(buf, 0, n, Charsets.UTF_8) else "" }
        if (head.contains("<style>") && head.contains(DailyHtml.CSS_MARK)) return
        val up = DailyHtml.upgrade(f.readText(Charsets.UTF_8)) ?: return
        f.writeBytes(up.toByteArray(Charsets.UTF_8))
    }

    fun append(f: File, date: String, rowsHtml: String, filterOn: Boolean = true) {
        val footer = DailyHtml.FOOTER.toByteArray(Charsets.UTF_8)
        if (!f.exists() || f.length() == 0L) f.writeBytes(DailyHtml.header(date, filterOn).toByteArray(Charsets.UTF_8) + footer)
        else upgradeIfStale(f)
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
