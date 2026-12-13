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

    /**
     * Makes a photographed document easier to read: evens out shadows and uneven light,
     * removes yellow/blue colour casts, whitens the paper and darkens the text.
     * Photos that are not paper-like (ID cards, coloured pages) only get a gentle
     * contrast boost, so their colours are kept.
     */
    fun enhanceDocument(src: Bitmap): Bitmap {
        val bmp = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        // 1. Estimate the paper colour everywhere: shrink, then "max" filter wipes out the text.
        val sw = max(8, w / 24)
        val sh = max(8, h / 24)
        var sp = IntArray(sw * sh)
        Bitmap.createScaledBitmap(bmp, sw, sh, true).getPixels(sp, 0, sw, 0, 0, sw, sh)
        repeat(3) { sp = maxFilter(sp, sw, sh) }
        sp = boxBlur(sp, sw, sh)
        val bg = IntArray(w * h)
        Bitmap.createScaledBitmap(Bitmap.createBitmap(sp, sw, sh, Bitmap.Config.ARGB_8888), w, h, true)
            .getPixels(bg, 0, w, 0, 0, w, h)

        // Is it paper? Bright, nearly grey background → full clean-up. Otherwise a gentle one.
        var lumSum = 0L
        var satSum = 0L
        for (c in sp) {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
            lumSum += (r * 299 + g * 587 + b * 114) / 1000
            satSum += if (mx == 0) 0 else (mx - mn) * 255 / mx
        }
        val bgLum = lumSum / sp.size
        val bgSat = satSum / sp.size
        val strength = when {
            bgLum > 120 && bgSat < 70 -> 1f
            bgLum > 90 && bgSat < 110 -> 0.5f
            else -> 0f
        }

        // 2. Divide by the paper colour (removes shadows and colour cast), blended by strength.
        val hist = IntArray(256)
        for (i in px.indices) {
            val c = px[i]
            val b0 = bg[i]
            var r = (c shr 16) and 255; var g = (c shr 8) and 255; var b = c and 255
            if (strength > 0f) {
                val nr = minOf(255, r * 255 / maxOf(((b0 shr 16) and 255), 100))
                val ng = minOf(255, g * 255 / maxOf(((b0 shr 8) and 255), 100))
                val nb = minOf(255, b * 255 / maxOf((b0 and 255), 100))
                r = (r + (nr - r) * strength).toInt()
                g = (g + (ng - g) * strength).toInt()
                b = (b + (nb - b) * strength).toInt()
            }
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            hist[(r * 299 + g * 587 + b * 114) / 1000]++
        }

        // 3. Levels: stretch so the darkest ink is near black and paper is white,
        //    with a slight curve that deepens text strokes.
        val total = px.size
        fun percentile(p: Double): Int {
            var acc = 0L
            val target = (total * p).toLong()
            for (v in 0..255) { acc += hist[v]; if (acc >= target) return v }
            return 255
        }
        val lo = percentile(0.01).coerceAtMost(90)
        val hi = maxOf(percentile(if (strength > 0f) 0.90 else 0.995), lo + 60).coerceAtMost(255)
        val gamma = if (strength > 0f) 1.25 else 1.08
        val lut = IntArray(256) { v ->
            val t = ((v - lo).toDouble() / (hi - lo)).coerceIn(0.0, 1.0)
            (Math.pow(t, gamma) * 255).toInt().coerceIn(0, 255)
        }
        for (i in px.indices) {
            val c = px[i]
            px[i] = (0xFF shl 24) or (lut[(c shr 16) and 255] shl 16) or (lut[(c shr 8) and 255] shl 8) or lut[c and 255]
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun maxFilter(p: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(p.size)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0
            for (dy in -1..1) {
                val yy = (y + dy).coerceIn(0, h - 1)
                for (dx in -1..1) {
                    val c = p[yy * w + (x + dx).coerceIn(0, w - 1)]
                    r = maxOf(r, (c shr 16) and 255); g = maxOf(g, (c shr 8) and 255); b = maxOf(b, c and 255)
                }
            }
            out[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    private fun boxBlur(p: IntArray, w: Int, h: Int, rad: Int = 2): IntArray {
        val out = IntArray(p.size)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0; var n = 0
            for (dy in -rad..rad) {
                val yy = (y + dy).coerceIn(0, h - 1)
                for (dx in -rad..rad) {
                    val c = p[yy * w + (x + dx).coerceIn(0, w - 1)]
                    r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++
                }
            }
            out[y * w + x] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        return out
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
