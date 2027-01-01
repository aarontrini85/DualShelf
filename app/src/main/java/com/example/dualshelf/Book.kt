package com.example.dualshelf

import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.github.junrar.Archive
import java.io.*
import java.util.zip.ZipFile

/** A comic or PDF. Use from one thread at a time. */
interface Book : Closeable {
    val count: Int
    fun page(i: Int, maxSide: Int): Bitmap?

    companion object {
        fun open(f: File): Book = when (f.extension.lowercase()) {
            "pdf" -> Pdf(f)
            else -> {
                // Check the header: many .cbr files are really zips, and vice versa
                val zip = f.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
                if (zip) Cbz(f) else Cbr(f)
            }
        }
    }
}

private fun isImage(n: String) =
    n.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp") &&
        !n.contains("__MACOSX")

/** Sorts page2 before page10. */
fun naturalKey(s: String) = Regex("\\d+").replace(s.lowercase()) { it.value.padStart(12, '0') }

private fun decode(bytes: ByteArray, maxSide: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / sample > maxSide) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample })
}

private class Cbz(f: File) : Book {
    private val zip = ZipFile(f)
    private val pages = zip.entries().asSequence().filter { isImage(it.name) }
        .sortedBy { naturalKey(it.name) }.toList()
    override val count = pages.size
    override fun page(i: Int, maxSide: Int) =
        decode(zip.getInputStream(pages[i]).use { it.readBytes() }, maxSide)
    override fun close() = zip.close()
}

private class Cbr(f: File) : Book {
    private val rar = Archive(f)
    private val pages = rar.fileHeaders.filter { !it.isDirectory && isImage(it.fileName) }
        .sortedBy { naturalKey(it.fileName) }
    override val count = pages.size
    override fun page(i: Int, maxSide: Int): Bitmap? {
        val out = ByteArrayOutputStream()
        rar.extractFile(pages[i], out)
        return decode(out.toByteArray(), maxSide)
    }
    override fun close() = rar.close()
}

private class Pdf(f: File) : Book {
    private val pdf = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
    override val count = pdf.pageCount
    override fun page(i: Int, maxSide: Int): Bitmap = pdf.openPage(i).use { p ->
        val s = maxSide.toFloat() / maxOf(p.width, p.height)
        Bitmap.createBitmap((p.width * s).toInt(), (p.height * s).toInt(), Bitmap.Config.ARGB_8888).also {
            it.eraseColor(Color.WHITE)
            p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }
    override fun close() = pdf.close()
}
