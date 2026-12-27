package com.pdfsigner.app.sign

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.pdfsigner.engine.SignatureImage
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Decodes a picked/captured signature image off the main thread, caps its
 * size and converts it to the engine's [SignatureImage]: RGB bytes plus an
 * alpha channel computed from the white background with the server's
 * algorithm (white_threshold=240, alpha_softness=10, via
 * [SignatureImage.fromArgbPixels]).
 */
object SignatureLoader {

    /** Matches the server's `MAX_IMAGE_PIXELS` (50 MP). */
    const val MAX_SOURCE_PIXELS = 50L * 1024 * 1024

    /** Downscale target: plenty for a ~4-inch signature at ~300 dpi. */
    const val MAX_EDGE = 1200

    sealed interface Result {
        class Ok(val signature: SignatureImage, val preview: Bitmap) : Result
        class Failed(val message: String) : Result
    }

    /**
     * [open] must return a fresh stream each call (bounds pass + decode pass).
     */
    fun load(open: () -> InputStream?): Result = try {
        loadInner(open)
    } catch (e: OutOfMemoryError) {
        Result.Failed("Image is too large to process.")
    } catch (e: Exception) {
        Result.Failed("Could not read the image.")
    }

    private fun loadInner(open: () -> InputStream?): Result {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) {
            return Result.Failed("That file is not a valid image.")
        }
        if (srcW.toLong() * srcH.toLong() > MAX_SOURCE_PIXELS) {
            return Result.Failed("Image resolution is too large (max 50 MP).")
        }

        var sample = 1
        while (srcW / sample > MAX_EDGE || srcH / sample > MAX_EDGE) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = open()?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return Result.Failed("Could not decode the image.")
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) {
            bmp.recycle()
            return Result.Failed("Could not decode the image.")
        }
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        bmp.recycle()

        val signature = SignatureImage.fromArgbPixels(argb, w, h)
        val alpha = signature.alpha!!
        // Preview shows exactly what gets embedded: RGB + computed alpha.
        val previewPixels = IntArray(w * h) { i ->
            (argb[i] and 0x00FFFFFF) or ((alpha[i].toInt() and 0xFF) shl 24)
        }
        val preview = Bitmap.createBitmap(previewPixels, w, h, Bitmap.Config.ARGB_8888)
        return Result.Ok(signature, preview)
    }

    /**
     * Encodes the normalized (downscaled) RGB pixels as an opaque PNG for
     * encrypted persistence. Restoring it re-runs the white-background alpha
     * extraction, yielding the same [SignatureImage]; storing this instead
     * of the original source image keeps SharedPreferences small even if the
     * picked photo/camera file was many megabytes.
     */
    fun encodeForStorage(signature: SignatureImage): ByteArray? {
        return try {
            val n = signature.width * signature.height
            val rgb = signature.rgb
            val pixels = IntArray(n) { i ->
                val r = rgb[i * 3].toInt() and 0xFF
                val g = rgb[i * 3 + 1].toInt() and 0xFF
                val b = rgb[i * 3 + 2].toInt() and 0xFF
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            val bmp = Bitmap.createBitmap(
                pixels, signature.width, signature.height, Bitmap.Config.ARGB_8888,
            )
            try {
                val out = ByteArrayOutputStream()
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
                out.toByteArray()
            } finally {
                bmp.recycle()
            }
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        }
    }
}
