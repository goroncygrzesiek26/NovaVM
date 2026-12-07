package com.novavm.app.overlay

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * VM framebuffer screenshot helper.
 *
 * Uses the exact same pixel format as `VmDisplayPipeline`: **RGBA8888, tightly packed,
 * `ByteOrder.LITTLE_ENDIAN` direct `ByteBuffer`** matching the negotiated RFB
 * `SetPixelFormat` (32bpp / depth 24 / little endian / true colour, red-shift 0,
 * green-shift 8, blue-shift 16). Can be loaded directly into an `ARGB_8888` bitmap via
 * `Bitmap.copyPixelsFromBuffer()` without per-pixel channel swizzling.
 *
 * Storage strategy:
 *  * API 29+: `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`,
 *    `RELATIVE_PATH = Pictures/NovaVM`, two-phase write using `IS_PENDING`;
 *  * API 26-28: `context.getExternalFilesDir(DIRECTORY_PICTURES)`, followed by
 *    `MediaScannerConnection` to index the file.
 */
object VmScreenshotHelper {

    /** Filename prefix identifying screenshots created by NovaVM. */
    const val FILE_PREFIX = "NovaVM"

    /** Maximum character length of the VM name segment in the filename (characters, not bytes). */
    const val MAX_NAME_LENGTH = 40

    /** Fallback name segment when sanitization strips all characters. */
    const val FALLBACK_NAME = "vm"

    /** Gallery album subdirectory name. */
    const val GALLERY_ALBUM = "NovaVM"

    private const val PNG_MIME = "image/png"
    private const val BYTES_PER_PIXEL = 4

    /**
     * Per-frame pixel memory budget (64 MiB ~ 4096x4096 RGBA).
     *
     * Larger frames would trigger `OutOfMemoryError` inside `Bitmap.createBitmap`, often
     * after a MediaStore entry has already been inserted, leaving an orphaned pending entry
     * or crashing the process. Failing early with `IllegalStateException` surfaces a clean
     * error to the caller.
     */
    private const val MAX_FRAME_BYTES = 64L * 1024L * 1024L

    /** Fixed UTC formatter so identical timestamps produce identical filenames across timezones. */
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US).withZone(ZoneOffset.UTC)

    /** Illegal filesystem characters plus ASCII control characters. */
    private val illegalChars = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F\\u007F]")

    /** Collapses whitespace (including full-width space and NBSP) into a single underscore. */
    private val whitespaceRun = Regex("[\\s\\u00A0\\u3000]+")

    private val underscoreRun = Regex("_+")

    // ------------------------------------------------------------ filename

    /**
     * Generates `NovaVM_<sanitized-vm-name>_<yyyyMMdd_HHmmss>.png`.
     *
     * Pure function using UTC timestamps with no I/O for deterministic unit tests.
     * Preserves Unicode letters/digits/`-`/`+`/`(`/`)`; replaces path separators, Windows
     * reserved characters, and control characters with `_`; collapses consecutive whitespace
     * to `_`; strips leading/trailing `_` and `.`.
     */
    @JvmStatic
    fun buildScreenshotFileName(vmName: String, timestampMs: Long): String {
        val slug = sanitizeNameSegment(vmName)
        val stamp = timestampFormatter.format(Instant.ofEpochMilli(timestampMs))
        return "${FILE_PREFIX}_${slug}_$stamp.png"
    }

    /** Exposed separately so UI previews can sanitize VM names without appending a timestamp. */
    @JvmStatic
    fun sanitizeNameSegment(vmName: String): String {
        val replaced = illegalChars.replace(vmName, "_")
        val spaced = whitespaceRun.replace(replaced, "_")
        val collapsed = underscoreRun.replace(spaced, "_")
        val trimmed = collapsed.trim('_', '.', ' ')
        val clipped = trimmed.take(MAX_NAME_LENGTH).trim('_', '.').trimEnd()
        return clipped.ifEmpty { FALLBACK_NAME }
    }

    // -------------------------------------------------------------- buffer

    /**
     * Encodes an RGBA8888 direct buffer as a PNG file and returns [targetFile].
     *
     * Reads from a `duplicate()` view so the caller's buffer position/limit remain untouched.
     * Throws [IllegalArgumentException] if remaining bytes are fewer than `width * height * 4`,
     * and [IllegalStateException] if PNG encoding fails.
     */
    @JvmStatic
    fun saveRgbaBufferAsPng(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        targetFile: File
    ): File {
        require(width > 0 && height > 0) { "Invalid framebuffer dimensions: ${width}x$height" }
        val required = width.toLong() * height.toLong() * BYTES_PER_PIXEL
        // duplicate() clones position/limit while sharing backing data; setting byte order doesn't mutate caller.
        val pixels = rgbaBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        require(pixels.remaining().toLong() >= required) {
            "RGBA buffer has only ${pixels.remaining()} bytes; ${width}x$height requires $required bytes"
        }

        targetFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                throw IllegalStateException("Failed to create screenshot directory: ${parent.absolutePath}")
            }
        }

        // `use` guarantees stream closure even if writePng throws during size/budget checks.
        FileOutputStream(targetFile).use { out ->
            writePng(pixels, width, height, out)
        }
        return targetFile
    }

    // ---------------------------------------------------------- public save

    /**
     * Saves a screenshot: gallery (`Pictures/NovaVM`) on API 29+, or app external pictures dir on API 26-28.
     *
     * On success, `Result.success` contains the content URI string (API 29+) or absolute path (API 26-28).
     * On failure, `Result.failure` contains the underlying exception for the caller to handle.
     */
    @JvmStatic
    fun captureToGalleryOrAppDir(
        context: Context,
        vmName: String,
        rgbaBytes: ByteArray,
        width: Int,
        height: Int
    ): Result<String> = runCatching {
        require(width > 0 && height > 0) { "Invalid framebuffer dimensions: ${width}x$height" }
        val required = width.toLong() * height.toLong() * BYTES_PER_PIXEL
        require(rgbaBytes.size.toLong() >= required) {
            "Insufficient screenshot bytes (${rgbaBytes.size}); ${width}x$height requires $required bytes"
        }
        check(required <= MAX_FRAME_BYTES) {
            "Screenshot frame too large: ${width}x$height requires $required bytes (limit $MAX_FRAME_BYTES bytes)"
        }
        val fileName = buildScreenshotFileName(vmName, System.currentTimeMillis())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveToMediaStore(context, fileName, rgbaBytes, width, height)
        } else {
            saveToAppPictures(context, fileName, rgbaBytes, width, height)
        }
    }

    // ------------------------------------------------------------- backends

    private fun saveToMediaStore(
        context: Context,
        fileName: String,
        rgbaBytes: ByteArray,
        width: Int,
        height: Int
    ): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, PNG_MIME)
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}${File.separator}$GALLERY_ALBUM"
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore rejected screenshot insert")

        try {
            val out = resolver.openOutputStream(uri, "w")
                ?: throw IllegalStateException("Failed to open MediaStore output stream")
            writePng(ByteBuffer.wrap(rgbaBytes), width, height, out)
            // Clear IS_PENDING so the image becomes visible in the gallery. Some providers
            // return 0 even on success, so retry once before failing to avoid orphaned pending rows.
            if (!clearPending(resolver, uri)) {
                if (!clearPending(resolver, uri)) {
                    throw IllegalStateException("MediaStore failed to clear IS_PENDING; screenshot will not appear in gallery")
                }
            }
        } catch (t: Throwable) {
            // Delete partial entries so the gallery isn't polluted with 0-byte or stuck-pending rows.
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return uri.toString()
    }

    /** Clears `IS_PENDING`; returns whether the provider reported at least one updated row. */
    private fun clearPending(resolver: android.content.ContentResolver, uri: android.net.Uri): Boolean {
        val pending = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        return runCatching { resolver.update(uri, pending, null, null) > 0 }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun saveToAppPictures(
        context: Context,
        fileName: String,
        rgbaBytes: ByteArray,
        width: Int,
        height: Int
    ): String {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: File(context.filesDir, GALLERY_ALBUM)
        val target = File(dir, fileName)
        saveRgbaBufferAsPng(ByteBuffer.wrap(rgbaBytes), width, height, target)
        // App-private pictures dirs aren't auto-indexed; notify MediaScanner explicitly.
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf(PNG_MIME),
                null
            )
        }
        return target.absolutePath
    }

    /**
     * Converts pixel buffer -> Bitmap -> PNG stream without temp files; recycles bitmap and closes stream on failure.
     *
     * Re-validates remaining buffer bytes here (MediaStore callers only validate ByteArray length,
     * and buffer position/limit may have been altered upstream): `copyPixelsFromBuffer` throws
     * `RuntimeException` on underflow while the Bitmap is already allocated on heap, so we must
     * recycle it before throwing.
     */
    private fun writePng(pixels: ByteBuffer, width: Int, height: Int, out: OutputStream) {
        // Always close the output stream on any branch (including validation errors) to avoid leaking fds.
        try {
            val required = width.toLong() * height.toLong() * BYTES_PER_PIXEL
            require(pixels.remaining().toLong() >= required) {
                "RGBA buffer has only ${pixels.remaining()} bytes; ${width}x$height requires $required bytes"
            }
            check(required <= MAX_FRAME_BYTES) {
                "Screenshot frame too large: ${width}x$height requires $required bytes (limit $MAX_FRAME_BYTES bytes)"
            }
            val bitmap = try {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                throw IllegalStateException("Out of memory allocating ${width}x$height screenshot bitmap")
            }
            try {
                bitmap.copyPixelsFromBuffer(pixels)
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encoding failed" }
                out.flush()
            } catch (_: OutOfMemoryError) {
                throw IllegalStateException("Out of memory encoding ${width}x$height screenshot")
            } finally {
                bitmap.recycle()
            }
        } finally {
            runCatching { out.close() }
        }
    }
}
