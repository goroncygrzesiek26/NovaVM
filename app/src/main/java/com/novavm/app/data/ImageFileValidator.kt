package com.novavm.app.data

import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Content-based gate for ROM imports.
 *
 * The SAF picker deliberately accepts any MIME type because disk images use a dozen
 * different extensions and Android's MIME mapping for `.img` / `.qcow2` is
 * unreliable. That makes a content check mandatory: a text file renamed to
 * `.img` must never be registered as a bootable guest image.
 *
 * Only two QEMU disk formats are represented in [ImportedRom.format]: `qcow2`
 * and `raw`. Compressed downloads (.xz/.gz), ISOs and ELF kernels are accepted
 * as `raw` because that is how they are handed to QEMU; the validator still
 * checks their magic so a random blob cannot slip through.
 */
object ImageFileValidator {

    /** A flat raw disk smaller than this is almost certainly not a guest image. */
    const val MIN_RAW_SIZE_BYTES = 1L * 1024 * 1024

    /** ISO9660 stores its volume identifier at 0x8001, so read a little more. */
    const val MIN_ISO_SIZE_BYTES = 32L * 1024

    private const val HEADER_BYTES = 32 * 1024 + 16

    private val QCOW2_MAGIC = byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte())
    private val ISO_MAGIC = "CD001".toByteArray(Charsets.US_ASCII)
    private val GZIP_MAGIC = byteArrayOf(0x1F.toByte(), 0x8B.toByte())
    private val XZ_MAGIC = byteArrayOf(
        0xFD.toByte(), 0x37.toByte(), 0x7A.toByte(), 0x58.toByte(), 0x5A.toByte(), 0x00.toByte()
    )
    private val ZIP_MAGIC = byteArrayOf(0x50.toByte(), 0x4B.toByte(), 0x03.toByte(), 0x04.toByte())
    private val ELF_MAGIC = byteArrayOf(0x7F.toByte(), 0x45.toByte(), 0x4C.toByte(), 0x46.toByte())

    /** Extensions accepted for an uncompressed, headerless raw disk image. */
    private val RAW_EXTENSIONS = setOf(
        "img", "raw", "iso", "vhd", "vhdx", "vmdk", "bin", "kernel", "elf"
    )

    /** Extensions whose content must carry the matching compression magic. */
    private val COMPRESSED_EXTENSIONS = mapOf(
        "xz" to XZ_MAGIC,
        "gz" to GZIP_MAGIC
    )

    /**
     * Returns the QEMU disk format (`qcow2` or `raw`) for a verified image.
     *
     * @throws IllegalArgumentException when [file] is not a plausible guest
     *   image; the message is safe to show directly in an error toast.
     */
    fun validate(file: File, fileName: String): String {
        val name = fileName.ifBlank { file.name }
        if (!file.isFile) {
            throw IllegalArgumentException("File not found: $name")
        }

        val size = file.length()
        val header = try {
            file.inputStream().use { stream -> readHeader(stream, HEADER_BYTES) }
        } catch (io: IOException) {
            throw IllegalArgumentException("Unable to read $name: ${io.message ?: "I/O error"}")
        }

        when {
            startsWith(header, QCOW2_MAGIC) && size >= 8L -> return RomRepository.FORMAT_QCOW2
            startsAt(header, ISO_OFFSET, ISO_MAGIC) && size >= MIN_ISO_SIZE_BYTES ->
                return RomRepository.FORMAT_RAW
            startsWith(header, ELF_MAGIC) -> return RomRepository.FORMAT_RAW
            startsWith(header, ZIP_MAGIC) -> throw IllegalArgumentException(
                "$name is a ZIP archive; use 'Import Runtime Archive' instead"
            )
            extensionOf(name) in COMPRESSED_EXTENSIONS -> {
                val ext = extensionOf(name)
                if (!startsWith(header, COMPRESSED_EXTENSIONS.getValue(ext))) {
                    throw IllegalArgumentException("$name has a .$ext extension but invalid content")
                }
                return RomRepository.FORMAT_RAW
            }
            extensionOf(name) in RAW_EXTENSIONS -> {
                if (size < MIN_RAW_SIZE_BYTES) {
                    throw IllegalArgumentException(
                        "$name is too small for a disk image (${formatBytes(size)}; need at least 1 MB)"
                    )
                }
                return RomRepository.FORMAT_RAW
            }
            else -> throw IllegalArgumentException(
                "Unsupported ROM file: $name. Expected .iso, .img, .qcow2, .raw, .vhd, " +
                    ".vmdk, .xz, .gz or a valid disk image header."
            )
        }
    }

    private fun readHeader(stream: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArray(limit)
        var filled = 0
        while (filled < limit) {
            val read = stream.read(out, filled, limit - filled)
            if (read < 0) break
            filled += read
        }
        return out.copyOf(filled)
    }

    private fun startsWith(header: ByteArray, magic: ByteArray): Boolean =
        startsAt(header, 0, magic)

    private fun startsAt(header: ByteArray, offset: Int, magic: ByteArray): Boolean {
        if (header.size < offset + magic.size) return false
        for (index in magic.indices) {
            if (header[offset + index] != magic[index]) return false
        }
        return true
    }

    private fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase(Locale.US)

    private fun formatBytes(bytes: Long): String =
        if (bytes < 1024L) "$bytes B" else "${bytes / 1024L} KB"

    private const val ISO_OFFSET = 0x8001
}
