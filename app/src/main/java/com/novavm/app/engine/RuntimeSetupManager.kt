package com.novavm.app.engine

import com.novavm.app.data.VmArchitecture
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/**
 * Installation layout and importer for runtime assets (QEMU executables + UEFI firmware).
 *
 * Directory layout:
 * ```
 * <rootDir>/runtime/
 *   bin/        qemu-system-aarch64 / qemu-system-x86_64 / qemu-img
 *   firmware/   edk2-aarch64-code.fd
 * ```
 *
 * Only allowlisted file names are accepted, binaries must be valid ELF files, and all writes
 * use `temp file + atomic rename` so an interrupted import never leaves a truncated executable
 * in the runtime directory. Like [com.novavm.app.data.RomRepository], this class has no Android
 * dependencies and runs directly in JVM unit tests.
 */
class RuntimeSetupManager(val rootDir: File) {

    /** Root runtime directory. */
    val runtimeDir: File = File(rootDir, RUNTIME_DIR_NAME)

    /** QEMU executable directory. */
    val binDir: File = File(runtimeDir, BIN_DIR_NAME)

    /** UEFI firmware directory. */
    val firmwareDir: File = File(runtimeDir, FIRMWARE_DIR_NAME)

    /** Shared libraries required by Termux-built QEMU binaries (`LD_LIBRARY_PATH`). */
    val libDir: File = File(runtimeDir, LIB_DIR_NAME)

    /** QEMU ROM/BIOS data directory (`-L`, e.g. SeaBIOS, VGABIOS, efi-virtio.rom). */
    val shareQemuDir: File = File(runtimeDir, SHARE_QEMU_DIR_NAME)

    companion object {
        const val RUNTIME_DIR_NAME = "runtime"
        const val BIN_DIR_NAME = "bin"
        const val FIRMWARE_DIR_NAME = "firmware"
        const val LIB_DIR_NAME = "lib"
        const val SHARE_QEMU_DIR_NAME = "share/qemu"
        private const val BUNDLED_LIBS_MARKER = ".bundled_libs_v2_gui"

        const val QEMU_AARCH64 = "qemu-system-aarch64"
        const val QEMU_X86_64 = "qemu-system-x86_64"
        const val QEMU_IMG = "qemu-img"
        const val UEFI_AARCH64 = "edk2-aarch64-code.fd"

        /** QEMU binaries that require the executable permission bit. */
        val EXECUTABLE_NAMES: Set<String> = setOf(QEMU_AARCH64, QEMU_X86_64, QEMU_IMG)

        /** Firmware files (not checked for an ELF header). */
        val FIRMWARE_NAMES: Set<String> = setOf(UEFI_AARCH64)

        /** All file names permitted in the runtime directory. */
        val ALLOWED_NAMES: Set<String> = EXECUTABLE_NAMES + FIRMWARE_NAMES

        /** Maximum total decompressed archive size: 512 MiB. */
        const val MAX_ARCHIVE_BYTES: Long = 512L * 1024L * 1024L

        /** Human-readable display label for the archive size cap. */
        const val MAX_ARCHIVE_LABEL = "512 MiB"

        private const val COPY_BUFFER = 64 * 1024
        private const val TMP_SUFFIX = ".tmp"

        /** ELF magic bytes: 0x7F 'E' 'L' 'F'. */
        private val ELF_MAGIC = byteArrayOf(
            0x7F,
            'E'.code.toByte(),
            'L'.code.toByte(),
            'F'.code.toByte()
        )
    }

    // ------------------------------------------------------------- Directory ops

    /** Creates `runtime/bin` and `runtime/firmware`. */
    fun ensureDirs() {
        listOf(runtimeDir, binDir, firmwareDir).forEach { dir ->
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
                throw IOException("Failed to create runtime directory: ${dir.absolutePath}")
            }
        }
    }

    // --------------------------------------------------------------- Inspection

    /**
     * Scans the runtime directory and returns the current status of each component.
     * Each component must exist and be non-empty; zero-byte files are treated as not installed.
     */
    fun inspect(): RuntimeStatus {
        val aarch64 = installedBinary(QEMU_AARCH64)
        val x86 = installedBinary(QEMU_X86_64)
        val qemuImg = installedBinary(QEMU_IMG)
        val firmware = installedFirmware(UEFI_AARCH64)

        return RuntimeStatus(
            qemuAarch64Path = aarch64?.absolutePath,
            qemuX86_64Path = x86?.absolutePath,
            qemuImgPath = qemuImg?.absolutePath,
            uefiArm64Path = firmware?.absolutePath,
            totalRuntimeBytes = directorySize(runtimeDir)
        )
    }

    /** Verifies whether [file] is an ELF binary by checking its first 4 magic bytes. */
    fun isValidElfBinary(file: File): Boolean {
        if (!file.isFile || file.length() < ELF_MAGIC.size) return false
        return try {
            file.inputStream().use { stream ->
                val header = ByteArray(ELF_MAGIC.size)
                stream.read(header) == ELF_MAGIC.size && header.contentEquals(ELF_MAGIC)
            }
        } catch (io: IOException) {
            false
        }
    }

    /** Returns the installed QEMU binary path for [arch], or null if not installed. */
    fun resolveQemuBinary(arch: VmArchitecture): String? = when (arch) {
        VmArchitecture.ARM64 -> installedBinary(QEMU_AARCH64)?.absolutePath
        VmArchitecture.X86_64 -> installedBinary(QEMU_X86_64)?.absolutePath
    }

    // --------------------------------------------------------------- Import

    /**
     * Imports a single file into the runtime directory.
     *
     * - Only the basename of [targetName] is kept, and it must be in the allowlist or [IllegalArgumentException] is thrown;
     * - QEMU binaries must pass ELF header validation or [IllegalArgumentException] is thrown;
     * - Writes to `<name>.tmp` first, renames into place after validation, then sets the executable bit.
     *
     * @return The final file written to disk.
     */
    fun importBinary(input: InputStream, targetName: String): File {
        val name = fileNameOf(targetName)
        if (name !in ALLOWED_NAMES) {
            throw IllegalArgumentException("Unsupported runtime file: $targetName")
        }
        val isExecutable = name in EXECUTABLE_NAMES
        val target = File(if (isExecutable) binDir else firmwareDir, name)
        val parent = target.parentFile ?: throw IOException("Invalid runtime directory: ${target.absolutePath}")
        ensureDir(parent)

        val temp = File(parent, name + TMP_SUFFIX)
        if (temp.exists() && !temp.delete()) {
            throw IOException("Failed to clean up temporary file: ${temp.absolutePath}")
        }

        try {
            input.use { stream ->
                temp.outputStream().use { output -> stream.copyTo(output, COPY_BUFFER) }
            }
            val written = temp.length()
            if (written <= 0L) {
                throw IOException("$name is empty; import aborted")
            }
            if (isExecutable && !isValidElfBinary(temp)) {
                throw IllegalArgumentException("$name is not a valid ELF executable; import aborted")
            }
            if (target.exists() && !target.delete()) {
                throw IOException("Failed to overwrite existing file: ${target.absolutePath}")
            }
            if (!temp.renameTo(target)) {
                // renameTo can fail across mount points; fall back to copy + delete.
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            if (isExecutable) {
                target.setExecutable(true, false)
            }
            return target
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    /**
     * Extracts allowlisted components from a `.zip` or `.deb` (`ar` + `data.tar.{xz,gz,bz2}`) runtime archive.
     *
     * Safety checks:
     * - Detects archive format by header magic (`!<arch>\n` for `.deb`, otherwise `.zip`);
     * - Validates every entry name and rejects `..`, absolute paths, or drive prefixes (Zip-Slip / Tar-Slip);
     * - Double-checks the target path via canonical path to ensure it stays inside `runtime/`;
     * - Aborts immediately if total extracted bytes exceed [MAX_ARCHIVE_BYTES];
     * - Skips non-allowlisted entries and QEMU binaries that fail ELF validation;
     * - Writes each entry via `temp file + rename` and sets the executable bit on QEMU binaries.
     *
     * @return List of files actually written (in archive order).
     */
    fun importRuntimeArchive(input: InputStream): List<File> {
        val buffered = if (input.markSupported()) input else BufferedInputStream(input)
        val magic = ByteArray(8)
        buffered.mark(magic.size)
        val readCount = buffered.read(magic)
        buffered.reset()

        val isDebAr = readCount == 8 &&
            magic[0] == '!'.code.toByte() &&
            magic[1] == '<'.code.toByte() &&
            magic[2] == 'a'.code.toByte() &&
            magic[3] == 'r'.code.toByte() &&
            magic[4] == 'c'.code.toByte() &&
            magic[5] == 'h'.code.toByte() &&
            magic[6] == '>'.code.toByte() &&
            magic[7] == '\n'.code.toByte()

        return if (isDebAr) {
            importDebArchive(buffered)
        } else {
            importZipArchive(buffered)
        }
    }

    private fun importDebArchive(input: InputStream): List<File> {
        val created = mutableListOf<File>()
        var extractedBytes = 0L
        val canonicalRoot = runtimeDir.canonicalFile

        ArArchiveInputStream(input).use { ar ->
            while (true) {
                val arEntry = ar.nextEntry ?: break
                val arName = arEntry.name.trimEnd('/')
                if (!arName.startsWith("data.tar")) continue

                val tarPayload: InputStream = when {
                    arName.endsWith(".xz") -> XZCompressorInputStream(ar)
                    arName.endsWith(".gz") -> GzipCompressorInputStream(ar)
                    arName.endsWith(".bz2") -> BZip2CompressorInputStream(ar)
                    arName == "data.tar" -> ar
                    else -> throw IOException("Unsupported .deb payload compression: $arName")
                }

                TarArchiveInputStream(tarPayload).use { tar ->
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        if (!entry.isFile) continue
                        val rawName = entry.name
                        val name = fileNameOf(rawName)
                        if (name !in ALLOWED_NAMES) continue

                        val written = extractArchiveEntry(
                            entryStream = tar,
                            rawName = rawName,
                            name = name,
                            canonicalRoot = canonicalRoot,
                            currentExtractedBytes = extractedBytes
                        )
                        extractedBytes = written.second
                        written.first?.let { created += it }
                    }
                }
                break
            }
        }
        return created
    }

    private fun importZipArchive(input: InputStream): List<File> {
        val created = mutableListOf<File>()
        var extractedBytes = 0L
        val canonicalRoot = runtimeDir.canonicalFile

        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                val rawName = entry.name
                val name = fileNameOf(rawName)

                if (name !in ALLOWED_NAMES) {
                    zip.closeEntry()
                    continue
                }

                val written = try {
                    extractArchiveEntry(
                        entryStream = zip,
                        rawName = rawName,
                        name = name,
                        canonicalRoot = canonicalRoot,
                        currentExtractedBytes = extractedBytes
                    )
                } catch (error: Throwable) {
                    runCatching { zip.closeEntry() }
                    throw error
                }
                zip.closeEntry()
                extractedBytes = written.second
                written.first?.let { created += it }
            }
        }
        return created
    }

    private fun extractArchiveEntry(
        entryStream: InputStream,
        rawName: String,
        name: String,
        canonicalRoot: File,
        currentExtractedBytes: Long
    ): Pair<File?, Long> {
        var extractedBytes = currentExtractedBytes
        val isExecutable = name in EXECUTABLE_NAMES
        val target = File(if (isExecutable) binDir else firmwareDir, name)
        val parent = target.parentFile ?: throw IOException("Invalid runtime directory: ${target.absolutePath}")
        ensureDir(parent)

        val canonicalTarget = target.absoluteFile.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
            throw IOException("Archive contains illegal path: $rawName")
        }

        val temp = File(parent, name + TMP_SUFFIX)
        temp.delete()
        var entryBytes = 0L
        try {
            temp.outputStream().use { output ->
                val buffer = ByteArray(COPY_BUFFER)
                while (true) {
                    val read = entryStream.read(buffer)
                    if (read < 0) break
                    entryBytes += read
                    extractedBytes += read
                    if (extractedBytes > MAX_ARCHIVE_BYTES) {
                        throw IOException("Archive exceeds $MAX_ARCHIVE_LABEL limit; extraction aborted")
                    }
                    output.write(buffer, 0, read)
                }
            }
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }

        if (entryBytes <= 0L) {
            temp.delete()
            return null to extractedBytes
        }
        if (isExecutable && !isValidElfBinary(temp)) {
            temp.delete()
            return null to extractedBytes
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        if (isExecutable) {
            target.setExecutable(true, false)
        }
        return target to extractedBytes
    }

    /**
     * Extracts bundled QEMU shared libraries (under `lib/`) and BIOS/ROM files (under `share/qemu/`)
     * from an APK asset zip once per install into `runtime/lib/` and `runtime/share/qemu/`.
     */
    @Synchronized
    fun installBundledLibsIfNeeded(openAsset: () -> InputStream?): Int {
        val marker = File(runtimeDir, BUNDLED_LIBS_MARKER)
        if (marker.isFile && libDir.isDirectory && (libDir.list()?.isNotEmpty() == true)) {
            return 0
        }
        val stream = openAsset() ?: return 0
        var count = 0
        val canonicalRoot = runtimeDir.canonicalFile
        ensureDir(libDir)
        ensureDir(shareQemuDir)

        stream.use { raw ->
            ZipInputStream(BufferedInputStream(raw)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    val normalized = entry.name.replace('\\', '/').trimStart('/')
                    if (normalized.contains("..") || normalized.contains(':')) {
                        zip.closeEntry()
                        continue
                    }
                    val target: File? = when {
                        normalized.startsWith("lib/") -> {
                            val base = normalized.substringAfterLast('/')
                            if (base.isNotBlank()) File(libDir, base) else null
                        }
                        normalized.startsWith("share/qemu/") -> {
                            val rel = normalized.removePrefix("share/qemu/")
                            if (rel.isNotBlank()) File(shareQemuDir, rel) else null
                        }
                        else -> null
                    }
                    if (target == null) {
                        zip.closeEntry()
                        continue
                    }
                    val parent = target.parentFile
                    if (parent != null) ensureDir(parent)
                    val canonicalTarget = target.absoluteFile.canonicalFile
                    if (!canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
                        zip.closeEntry()
                        continue
                    }
                    val temp = File(target.parentFile, target.name + TMP_SUFFIX)
                    temp.delete()
                    try {
                        temp.outputStream().use { out -> zip.copyTo(out, COPY_BUFFER) }
                        if (target.exists()) target.delete()
                        if (!temp.renameTo(target)) {
                            temp.copyTo(target, overwrite = true)
                            temp.delete()
                        }
                        target.setReadable(true, false)
                        count++
                    } catch (error: Throwable) {
                        temp.delete()
                        throw error
                    } finally {
                        zip.closeEntry()
                    }
                }
            }
        }
        if (count > 0) {
            marker.writeText("count=$count\n")
        }
        return count
    }

    // --------------------------------------------------------------- helpers

    private fun installedBinary(name: String): File? =
        File(binDir, name).takeIf { it.isFile && it.length() > 0L }

    private fun installedFirmware(name: String): File? =
        File(firmwareDir, name).takeIf { it.isFile && it.length() > 0L }

    /**
     * Extracts only the basename and rejects `..`, absolute paths, or drive prefixes.
     *
     * Out-of-bounds paths throw [IOException] here before allowlist validation runs.
     */
    private fun fileNameOf(raw: String): String {
        val normalized = raw.replace('\\', '/')
        if (normalized.contains("..") || normalized.startsWith("/") || normalized.contains(':')) {
            throw IOException("Illegal path: $raw")
        }
        return normalized.trim('/').substringAfterLast('/')
    }

    private fun ensureDir(dir: File) {
        if (dir.isDirectory) return
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Failed to create directory: ${dir.absolutePath}")
        }
    }

    private fun directorySize(dir: File): Long {
        if (!dir.isDirectory) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}

/**
 * Snapshot of runtime installation status; all paths are absolute, or null if not installed.
 */
data class RuntimeStatus(
    val qemuAarch64Path: String?,
    val qemuX86_64Path: String?,
    val qemuImgPath: String?,
    val uefiArm64Path: String?,
    val totalRuntimeBytes: Long
) {

    /** At least one usable QEMU system emulator is installed. */
    val hasAnyQemu: Boolean
        get() = !qemuAarch64Path.isNullOrBlank() || !qemuX86_64Path.isNullOrBlank()

    /** Whether the ARM64 UEFI firmware is in place. */
    val hasFirmware: Boolean
        get() = !uefiArm64Path.isNullOrBlank()

    /** Whether minimum requirements to boot a VM are met: QEMU + firmware. */
    val isReady: Boolean
        get() = hasAnyQemu && hasFirmware

    /** Whether disk image management is available (qcow2 requires qemu-img). */
    val canManageImages: Boolean
        get() = !qemuImgPath.isNullOrBlank()
}
