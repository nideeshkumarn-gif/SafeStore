package com.safestore.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import kotlin.math.max

object Media {
    fun decodeImage(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val rotation = exifRotation(bytes)
        if (rotation == 0) return bmp
        val m = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun exifRotation(bytes: ByteArray): Int = try {
        when (ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    /** JPEG bytes for an edited page; transparent areas become white. */
    fun toJpeg(bmp: Bitmap, quality: Int = 92): ByteArray {
        val flat = if (bmp.hasAlpha()) {
            val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.drawBitmap(bmp, 0f, 0f, null)
            out
        } else bmp
        val stream = ByteArrayOutputStream()
        flat.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        return stream.toByteArray()
    }

    fun thumbnail(context: Context, mime: String, bytes: ByteArray, size: Int): Bitmap? = when {
        mime.startsWith("image/") -> decodeImage(bytes, size)
        mime == "application/pdf" -> {
            val tmp = File.createTempFile("thumb", ".pdf", context.cacheDir)
            try {
                tmp.writeBytes(bytes)
                PdfSource(tmp).use { it.render(0, size) }
            } finally {
                tmp.delete()
            }
        }
        else -> null
    }
}

/** Thread-safe wrapper around PdfRenderer that renders pages on demand. */
class PdfSource(file: File) : Closeable {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = try {
        PdfRenderer(pfd)
    } catch (e: Exception) {
        pfd.close(); throw e
    }
    private val lock = Any()
    private var closed = false

    val pageCount: Int = renderer.pageCount
    val ratios: List<Float> = (0 until pageCount).map { i ->
        renderer.openPage(i).use { it.width.toFloat() / it.height.coerceAtLeast(1) }
    }

    fun render(index: Int, width: Int): Bitmap? = synchronized(lock) {
        if (closed || index !in 0 until pageCount) return null
        renderer.openPage(index).use { page ->
            val h = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(android.graphics.Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    }

    override fun close() {
        synchronized(lock) {
            if (!closed) {
                closed = true
                renderer.close()
                pfd.close()
            }
        }
    }
}

sealed interface PageItem {
    val file: DocFile

    class ImagePage(override val file: DocFile, val bitmap: Bitmap) : PageItem
    class PdfPage(override val file: DocFile, val source: PdfSource, val index: Int) : PageItem
    class OtherPage(override val file: DocFile, val broken: Boolean = false) : PageItem
}

/** Decrypted pages of one document, held only while the viewer is open. */
class DocPages(
    val items: List<PageItem>,
    private val closeables: List<Closeable>,
    private val temps: List<File>,
) : Closeable {
    override fun close() {
        closeables.forEach { runCatching { it.close() } }
        temps.forEach { it.delete() }
    }
}
