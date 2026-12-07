package com.yiddishai.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Photo import for photo questions: whatever the camera or the
 * gallery hands over is downscaled hard (max 1024px on the long
 * side, JPEG quality 80 — the server rejects very large images and
 * a smaller file uploads faster) and saved as a plain JPEG in the
 * app's own files/photos/ folder, so the conversation store can
 * point at it forever. EXIF rotation is honoured, so a sideways
 * camera shot arrives upright. All functions are blocking IO —
 * call them off the UI thread.
 */
object Photos {

    private const val MAX_SIDE = 1024

    /** Filename counter: several imports can land in the same millisecond (multi-photo picks). */
    private var nameCounter = 0

    fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "photos")
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** Import a gallery pick (content URI). Returns the saved file, or null. */
    fun importFromUri(ctx: Context, uri: Uri): File? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val rotation = try {
                ctx.contentResolver.openInputStream(uri)?.use { rotationOf(it) } ?: 0
            } catch (e: Exception) { 0 }
            finish(ctx, bmp, rotation)
        } catch (e: Exception) { null }
    }

    /** Import a camera capture that was written straight into our photos folder. Returns the processed file, or null. */
    fun importFromFile(ctx: Context, src: File): File? {
        return try {
            if (!src.exists() || src.length() == 0L) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
            val bmp = BitmapFactory.decodeFile(src.absolutePath, opts) ?: return null
            val rotation = try { rotationOf(ExifInterface(src.absolutePath)) } catch (e: Exception) { 0 }
            val out = finish(ctx, bmp, rotation)
            if (out != null && out.absolutePath != src.absolutePath) src.delete()
            out
        } catch (e: Exception) { null }
    }

    private fun sampleSize(w: Int, h: Int): Int {
        var s = 1
        var lw = w
        var lh = h
        while (maxOf(lw, lh) > MAX_SIDE) {
            s *= 2
            lw /= 2
            lh /= 2
        }
        return s
    }

    private fun rotationOf(exif: ExifInterface): Int =
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

    private fun rotationOf(input: InputStream): Int = rotationOf(ExifInterface(input))

    /** Rotate if needed, then write the final JPEG into photos/. The source bitmap is recycled. */
    private fun finish(ctx: Context, bmp: Bitmap, rotation: Int): File? {
        return try {
            val out = if (rotation != 0) {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (r !== bmp) bmp.recycle()
                r
            } else bmp
            val f = File(dir(ctx), "photo_" + System.currentTimeMillis() + "_" + (nameCounter++) + ".jpg")
            FileOutputStream(f).use { out.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            out.recycle()
            if (f.exists() && f.length() > 0) f else null
        } catch (e: Exception) { null }
    }

    /** A small decoded thumbnail for a chat row (null when the file is gone or unreadable). */
    fun thumbnail(path: String, maxPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0) return null
            var s = 1
            var lw = bounds.outWidth
            while (lw > maxPx) { s *= 2; lw /= 2 }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
        } catch (e: Exception) { null }
    }

    /** A larger decode for the full-screen viewer. */
    fun fullBitmap(path: String): Bitmap? = thumbnail(path, 2048)
}
