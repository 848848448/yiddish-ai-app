package com.yiddishai.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Document import for document questions — the [Photos] pattern for
 * files. Whatever the picker hands over is copied as-is into the
 * app's own files/docs/ folder, so the conversation store can point
 * at it forever (and Regenerate can re-run the pipeline from it).
 *
 * Two kinds:
 *  - Text (.txt/.md/.csv): the bytes are capped at 2 MB at import;
 *    at send time the stored file is decoded (strict UTF-8, falling
 *    back to windows-1255 for older Hebrew/Yiddish files) and the
 *    text goes to /api/doc.
 *  - PDF: at send time the first [MAX_PDF_PAGES] pages are rendered
 *    with PdfRenderer (long side at most 1024px, JPEG 80 — the same
 *    sizing as the photo pipeline) and read by the vision model;
 *    the combined page text then goes to /api/doc.
 *
 * All functions are blocking IO — call them off the UI thread
 * (pageCount is the one exception the chat rows use; it only reads
 * the PDF header).
 */
object Docs {

    private const val MAX_TEXT_BYTES = 2 * 1024 * 1024
    private const val MAX_PDF_BYTES = 25 * 1024 * 1024
    private const val MAX_PDF_PAGES = 3
    private const val MAX_SIDE = 1024

    fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "docs")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun isPdf(name: String): Boolean = name.lowercase().endsWith(".pdf")

    fun isText(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".csv")
    }

    /**
     * Copy a picked document (content URI) into docs/. [name] is the
     * display name (already extension-completed by the caller); it
     * decides the byte cap and is sanitized into the stored filename.
     * Returns the stored file, or null when unreadable or over cap.
     */
    fun importFromUri(ctx: Context, uri: Uri, name: String): File? {
        return try {
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "document" }
            val cap = if (isPdf(safe)) MAX_PDF_BYTES else MAX_TEXT_BYTES
            val out = File(dir(ctx), System.currentTimeMillis().toString() + "_" + safe)
            val input = ctx.contentResolver.openInputStream(uri) ?: return null
            var copied = false
            input.use { ins ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    copied = true
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > cap) { copied = false; break }
                        fos.write(buf, 0, n)
                    }
                }
            }
            if (copied && out.exists() && out.length() > 0) out else { out.delete(); null }
        } catch (e: Exception) { null }
    }

    /**
     * Decode a stored text file: strict UTF-8 first (a BOM is
     * stripped), windows-1255 when the bytes are not valid UTF-8.
     * Null when the file cannot be read at all.
     */
    fun decodeText(f: File): String? {
        return try {
            val bytes = f.readBytes()
            val decoded = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: CharacterCodingException) {
                String(bytes, charset("windows-1255"))
            }
            decoded.removePrefix("\uFEFF")
        } catch (e: Exception) { null }
    }

    /**
     * Render up to the first [MAX_PDF_PAGES] pages of a stored PDF to
     * JPEG bytes, longest side at most [MAX_SIDE] px. Pages render
     * onto white (PDF pages are transparent; JPEG has no alpha, so
     * without the fill the text would sit on black). A page that
     * fails to render is skipped; an unopenable file gives an
     * empty list.
     */
    fun pdfPageJpegs(f: File): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val n = minOf(renderer.pageCount, MAX_PDF_PAGES)
                    for (i in 0 until n) {
                        try {
                            renderer.openPage(i).use { page ->
                                val scale = MAX_SIDE.toFloat() / maxOf(page.width, page.height)
                                val w = (page.width * scale).toInt().coerceAtLeast(1)
                                val h = (page.height * scale).toInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val baos = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 80, baos)
                                bmp.recycle()
                                out.add(baos.toByteArray())
                            }
                        } catch (e: Exception) { /* one bad page does not sink the document */ }
                    }
                }
            }
        } catch (e: Exception) { /* not a readable PDF — the caller treats an empty list as failure */ }
        return out
    }

    /** Page count of a stored PDF (0 when unreadable) — for the chat row's "PDF · N pages" line. */
    fun pageCount(f: File): Int {
        return try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            }
        } catch (e: Exception) { 0 }
    }
}
