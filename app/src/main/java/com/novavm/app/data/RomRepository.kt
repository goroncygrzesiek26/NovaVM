package com.novavm.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

@Serializable
internal data class ImportedRomFile(
    val version: Int = 1,
    val roms: List<ImportedRom> = emptyList()
)

/**
 * Curated open-source guest images plus user-imported disk/kernel images.
 *
 * Like [VmRepository] this is Android-free: everything lives under a plain
 * directory, so the catalogue and import flow are unit-testable.
 */
class RomRepository(
    val rootDir: File,
    private val json: Json = VmRepository.defaultJson,
    private val clock: () -> Long = System::currentTimeMillis
) {

    val romsDir: File = File(rootDir, "roms")
    val imagesDir: File = File(romsDir, "images")
    val indexFile: File = File(romsDir, "roms.json")

    /** Last known-good snapshot of [indexFile], refreshed on every save. */
    val indexBackupFile: File = File(romsDir, "roms.json.bak")

    /** Static catalogue of freely redistributable images. */
    val catalog: List<RomCatalogItem> = builtInCatalog()

    companion object {
        const val FORMAT_QCOW2 = "qcow2"
        const val FORMAT_RAW = "raw"
        private const val COPY_BUFFER = 64 * 1024

        /** Four byte QCOW2 magic "QFI\xfb". */
        val QCOW2_MAGIC = byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte())

        fun builtInCatalog(): List<RomCatalogItem> = listOf(
            // ------------------------------------------------------------ Android
            RomCatalogItem(
                id = "android-x86-9",
                name = "Android-x86",
                version = "9.0-r2",
                architecture = VmArchitecture.X86_64,
                category = "Android",
                description = "Mainline Android-x86 desktop edition with VirtIO GPU hardware acceleration, ready out of the box.",
                downloadUrl = "https://sourceforge.net/projects/android-x86/files/Release%209.0/android-x86_64-9.0-r2.iso/download",
                sourceUrl = "https://www.android-x86.org/",
                license = "GPL-2.0 / Apache-2.0",
                approxSizeMb = 921,
                fileName = "android-x86_64-9.0-r2.iso",
                // SourceForge `/download` lands on a mirror selector page, while the
                // downloads host serves the raw file directly; keep both as fallbacks.
                extraMirrors = listOf(
                    "https://downloads.sourceforge.net/project/android-x86/" +
                        "Release%209.0/android-x86_64-9.0-r2.iso"
                ),
                tags = listOf("Recommended", "Desktop Android", "VirtIO")
            ),
            RomCatalogItem(
                id = "android-x86-8",
                name = "Android-x86",
                version = "8.1-r6",
                architecture = VmArchitecture.X86_64,
                category = "Android",
                description = "Android 8.1 desktop edition with a smaller footprint, forgiving on older hardware and lower RAM.",
                downloadUrl = "https://sourceforge.net/projects/android-x86/files/Release%208.1/android-x86_64-8.1-r6.iso/download",
                sourceUrl = "https://www.android-x86.org/",
                license = "GPL-2.0 / Apache-2.0",
                approxSizeMb = 810,
                fileName = "android-x86_64-8.1-r6.iso",
                extraMirrors = listOf(
                    "https://downloads.sourceforge.net/project/android-x86/" +
                        "Release%208.1/android-x86_64-8.1-r6.iso"
                ),
                tags = listOf("Lightweight")
            ),
            RomCatalogItem(
                id = "android-x86-7",
                name = "Android-x86",
                version = "7.1-r5",
                architecture = VmArchitecture.X86_64,
                category = "Android",
                description = "Android 7.1 release with the lowest resource usage, suitable for older devices running a single app.",
                downloadUrl = "https://sourceforge.net/projects/android-x86/files/Release%207.1/android-x86_64-7.1-r5.iso/download",
                sourceUrl = "https://www.android-x86.org/",
                license = "GPL-2.0 / Apache-2.0",
                approxSizeMb = 830,
                fileName = "android-x86_64-7.1-r5.iso",
                extraMirrors = listOf(
                    "https://downloads.sourceforge.net/project/android-x86/" +
                        "Release%207.1/android-x86_64-7.1-r5.iso"
                ),
                tags = listOf("Low Spec", "Legacy")
            ),
            RomCatalogItem(
                id = "aosp-gsi-13",
                name = "AOSP GSI",
                version = "ci-20250415 (TrebleDroid)",
                architecture = VmArchitecture.ARM64,
                category = "Android",
                description = "Vanilla AOSP Generic System Image (GSI) maintained by TrebleDroid, " +
                    "arm64 A/B partition layout, boots directly on an ARM64 virt board.",
                downloadUrl = "https://github.com/TrebleDroid/treble_experimentations/releases/download/ci-20250415/system-td-arm64-ab-vanilla.img.xz",
                sourceUrl = "https://github.com/TrebleDroid/treble_experimentations",
                license = "Apache-2.0",
                approxSizeMb = 780,
                fileName = "system-td-arm64-ab-vanilla.img.xz",
                tags = listOf("ARM64", "Vanilla AOSP")
            ),

            // -------------------------------------------------------- Lightweight Linux
            RomCatalogItem(
                id = "alpine-arm64",
                name = "Alpine Linux",
                version = "3.20.3 Standard",
                architecture = VmArchitecture.ARM64,
                category = "Lightweight Linux",
                description = "musl-based Linux distribution via official CDN, boots in under 300 MB, ideal for console VMs.",
                downloadUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-standard-3.20.3-aarch64.iso",
                sourceUrl = "https://gitlab.alpinelinux.org/alpine/aports",
                license = "MIT",
                approxSizeMb = 190,
                fileName = "alpine-standard-3.20.3-aarch64.iso",
                tags = listOf("Fast Boot", "Recommended", "Official CDN")
            ),
            RomCatalogItem(
                id = "alpine-x86_64",
                name = "Alpine Linux",
                version = "3.20.3 Virt",
                architecture = VmArchitecture.X86_64,
                category = "Lightweight Linux",
                description = "Alpine virt edition trimmed specifically for virtualization without unnecessary firmware or drivers.",
                downloadUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/x86_64/alpine-virt-3.20.3-x86_64.iso",
                sourceUrl = "https://gitlab.alpinelinux.org/alpine/aports",
                license = "MIT",
                approxSizeMb = 62,
                fileName = "alpine-virt-3.20.3-x86_64.iso",
                tags = listOf("Fast Boot", "Official CDN")
            ),
            RomCatalogItem(
                id = "tinycore-x86_64",
                name = "Tiny Core Linux",
                version = "15.0 (CorePure64)",
                architecture = VmArchitecture.X86_64,
                category = "Lightweight Linux",
                description = "Complete graphical desktop OS in just 24 MB, runs entirely in RAM and boots in seconds.",
                downloadUrl = "http://tinycorelinux.net/15.x/x86_64/release/CorePure64-15.0.iso",
                sourceUrl = "http://tinycorelinux.net/",
                license = "GPL-2.0",
                approxSizeMb = 24,
                mirrorUrl = "http://distro.ibiblio.org/tinycorelinux/15.x/x86_64/release/CorePure64-15.0.iso",
                fileName = "CorePure64-15.0.iso",
                tags = listOf("24 MB Only", "Desktop GUI")
            ),
            RomCatalogItem(
                id = "debian-arm64",
                name = "Debian GNU/Linux",
                version = "12 (bookworm) Cloud",
                architecture = VmArchitecture.ARM64,
                category = "Lightweight Linux",
                description = "Official Debian 12 cloud image (QCOW2) with pre-installed kernel and cloud-init, served from USTC mirror.",
                downloadUrl = "https://mirrors.ustc.edu.cn/debian-cdimage/cloud/bookworm/latest/debian-12-generic-arm64.qcow2",
                sourceUrl = "https://www.debian.org/",
                license = "DFSG / GPL",
                approxSizeMb = 380,
                fileName = "debian-12-generic-arm64.qcow2",
                tags = listOf("QCOW2", "Ready to Boot", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "debian-x86_64",
                name = "Debian GNU/Linux",
                version = "12 (bookworm) Cloud",
                architecture = VmArchitecture.X86_64,
                category = "Lightweight Linux",
                description = "Official Debian 12 cloud image (QCOW2) for x86_64 VirtIO virtual boards.",
                downloadUrl = "https://mirrors.ustc.edu.cn/debian-cdimage/cloud/bookworm/latest/debian-12-generic-amd64.qcow2",
                sourceUrl = "https://www.debian.org/",
                license = "DFSG / GPL",
                approxSizeMb = 390,
                fileName = "debian-12-generic-amd64.qcow2",
                tags = listOf("QCOW2", "Ready to Boot", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "debian-13-x86_64",
                name = "Debian GNU/Linux",
                version = "13 (trixie) Cloud",
                architecture = VmArchitecture.X86_64,
                category = "Lightweight Linux",
                description = "Official Debian 13 cloud image (QCOW2) with a newer kernel and software stack, served from USTC mirror.",
                downloadUrl = "https://mirrors.ustc.edu.cn/debian-cdimage/cloud/trixie/latest/debian-13-generic-amd64.qcow2",
                sourceUrl = "https://www.debian.org/",
                license = "DFSG / GPL",
                approxSizeMb = 400,
                fileName = "debian-13-generic-amd64.qcow2",
                tags = listOf("QCOW2", "Newer Kernel", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "ubuntu-arm64",
                name = "Ubuntu Server",
                version = "24.04 LTS (Noble)",
                architecture = VmArchitecture.ARM64,
                category = "Lightweight Linux",
                description = "Ubuntu 24.04 LTS cloud image with 5-year support, pre-installed kernel, and cloud-init.",
                downloadUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-arm64.img",
                sourceUrl = "https://cloud-images.ubuntu.com/noble/current/",
                license = "GPL-3.0 / Ubuntu Component Licenses",
                approxSizeMb = 620,
                mirrorUrl = "https://mirrors.ustc.edu.cn/ubuntu-cloud-images/noble/current/noble-server-cloudimg-arm64.img",
                fileName = "noble-server-cloudimg-arm64.img",
                tags = listOf("LTS", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "ubuntu-x86_64",
                name = "Ubuntu Server",
                version = "24.04 LTS (Noble)",
                architecture = VmArchitecture.X86_64,
                category = "Lightweight Linux",
                description = "Ubuntu 24.04 LTS cloud image ready for x86_64 VirtIO boards.",
                downloadUrl = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-amd64.img",
                sourceUrl = "https://cloud-images.ubuntu.com/noble/current/",
                license = "GPL-3.0 / Ubuntu Component Licenses",
                approxSizeMb = 640,
                mirrorUrl = "https://mirrors.ustc.edu.cn/ubuntu-cloud-images/noble/current/noble-server-cloudimg-amd64.img",
                fileName = "noble-server-cloudimg-amd64.img",
                tags = listOf("LTS", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "ubuntu-jammy-arm64",
                name = "Ubuntu Server",
                version = "22.04 LTS (Jammy)",
                architecture = VmArchitecture.ARM64,
                category = "Lightweight Linux",
                description = "Previous LTS release with a mature ecosystem and compact image, great for long-running ARM64 service VMs.",
                downloadUrl = "https://cloud-images.ubuntu.com/jammy/current/jammy-server-cloudimg-arm64.img",
                sourceUrl = "https://cloud-images.ubuntu.com/jammy/current/",
                license = "GPL-3.0 / Ubuntu Component Licenses",
                approxSizeMb = 680,
                fileName = "jammy-server-cloudimg-arm64.img",
                tags = listOf("LTS", "Mature")
            ),
            RomCatalogItem(
                id = "ubuntu-jammy-x86_64",
                name = "Ubuntu Server",
                version = "22.04 LTS (Jammy)",
                architecture = VmArchitecture.X86_64,
                category = "Lightweight Linux",
                description = "Ubuntu 22.04 LTS x86_64 cloud image prioritizing compatibility and stability.",
                downloadUrl = "https://cloud-images.ubuntu.com/jammy/current/jammy-server-cloudimg-amd64.img",
                sourceUrl = "https://cloud-images.ubuntu.com/jammy/current/",
                license = "GPL-3.0 / Ubuntu Component Licenses",
                approxSizeMb = 700,
                fileName = "jammy-server-cloudimg-amd64.img",
                tags = listOf("LTS", "Stable")
            ),

            // ------------------------------------------------------ Dev & Security
            RomCatalogItem(
                id = "kali-arm64",
                name = "Kali Linux",
                version = "2026.3 NetInst",
                architecture = VmArchitecture.ARM64,
                category = "Dev & Security",
                description = "Kali network installer image allowing on-demand selection of pentest tools with a much smaller download.",
                downloadUrl = "https://cdimage.kali.org/current/kali-linux-2026.3-installer-netinst-arm64.iso",
                sourceUrl = "https://www.kali.org/get-kali/",
                license = "GPL-3.0 / Individual Tool Licenses",
                approxSizeMb = 100,
                mirrorUrl = "https://mirrors.ustc.edu.cn/kali-images/current/kali-linux-2026.3-installer-netinst-arm64.iso",
                fileName = "kali-linux-2026.3-installer-netinst-arm64.iso",
                tags = listOf("Security", "ARM64", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "kali-x86_64",
                name = "Kali Linux",
                version = "2026.3 NetInst",
                architecture = VmArchitecture.X86_64,
                category = "Dev & Security",
                description = "Kali network installer image for x86_64; pick only the toolsets you need during setup to keep disk usage compact.",
                downloadUrl = "https://cdimage.kali.org/current/kali-linux-2026.3-installer-netinst-amd64.iso",
                sourceUrl = "https://www.kali.org/get-kali/",
                license = "GPL-3.0 / Individual Tool Licenses",
                approxSizeMb = 95,
                mirrorUrl = "https://mirrors.ustc.edu.cn/kali-images/current/kali-linux-2026.3-installer-netinst-amd64.iso",
                fileName = "kali-linux-2026.3-installer-netinst-amd64.iso",
                tags = listOf("Security", "x86_64", "USTC Mirror")
            ),
            RomCatalogItem(
                id = "arch-arm64",
                name = "Arch Linux ARM",
                version = "aarch64 latest",
                architecture = VmArchitecture.ARM64,
                category = "Dev & Security",
                description = "Official Arch Linux ARM rolling-release rootfs tarball for custom environments, " +
                    "with USTC and Aliyun mirrors.",
                downloadUrl = "https://mirrors.ustc.edu.cn/archlinuxarm/os/ArchLinuxARM-aarch64-latest.tar.gz",
                sourceUrl = "https://archlinuxarm.org/",
                license = "GPL-2.0 and others",
                approxSizeMb = 640,
                mirrorUrl = "https://mirrors.aliyun.com/archlinuxarm/os/ArchLinuxARM-aarch64-latest.tar.gz",
                fileName = "ArchLinuxARM-aarch64-latest.tar.gz",
                tags = listOf("Rolling Release", "USTC Mirror", "Aliyun Mirror")
            )
        )

        /** List of non-blank [RomCatalogItem.fileName] values in the catalog, reused for "already downloaded" checks. */
        fun catalogFileNames(items: List<RomCatalogItem> = builtInCatalog()): List<String> =
            items.map { it.fileName }.filter { it.isNotBlank() }
    }

    // ---------------------------------------------------------------- index

    private fun ensureDirs() {
        listOf(romsDir, imagesDir).forEach { dir ->
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
                throw IOException("Unable to create ${dir.absolutePath}")
            }
        }
    }

    @Synchronized
    fun loadAll(): List<ImportedRom> {
        if (!indexFile.exists()) return emptyList()
        val raw = JsonPersistence.readOrNull(indexFile) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        parseRoms(raw)?.let { return it }

        // The index exists and is non-empty, yet does not parse. Recover the last
        // good catalogue instead of pretending the user imported nothing, and
        // keep the unreadable bytes aside so a later save cannot destroy them.
        val recovered = JsonPersistence.readOrNull(indexBackupFile)?.let(::parseRoms)
        JsonPersistence.preserveCorrupt(indexFile, clock())
        if (recovered != null) {
            // Repair the index so the next save starts from good state again.
            runCatching {
                JsonPersistence.writeAtomically(indexFile, encodeRoms(recovered))
            }
            return recovered
        }
        return emptyList()
    }

    @Synchronized
    fun saveAll(roms: List<ImportedRom>) {
        ensureDirs()
        // Only a parseable index is worth keeping as the fallback snapshot; a
        // corrupt one must not overwrite the last good backup.
        JsonPersistence.backupIfValid(indexFile, indexBackupFile) { parseRoms(it) != null }
        JsonPersistence.writeAtomically(indexFile, encodeRoms(roms))
    }

    private fun encodeRoms(roms: List<ImportedRom>): String =
        json.encodeToString(ImportedRomFile(roms = roms))

    /** Parses an import index, or null when [raw] cannot be decoded. */
    private fun parseRoms(raw: String): List<ImportedRom>? {
        if (raw.isBlank()) return null
        runCatching { json.decodeFromString<ImportedRomFile>(raw).roms }
            .getOrNull()
            ?.let { return it }
        // Tolerate a bare JSON array written by older builds.
        runCatching { json.decodeFromString<List<ImportedRom>>(raw) }
            .getOrNull()
            ?.let { return it }
        return null
    }

    fun imported(): List<ImportedRom> = loadAll()

    fun find(id: String): ImportedRom? = loadAll().firstOrNull { it.id == id }

    fun catalogItem(id: String): RomCatalogItem? = catalog.firstOrNull { it.id == id }

    // --------------------------------------------------------------- import

    /**
     * Copies [input] into `roms/images/<name>` and registers it. The file
     * extension is preserved, and collisions get a `-1`, `-2`, ... suffix.
     *
     * The copy is validated by content before it enters the index: anything
     * that is not a plausible qcow2/ISO/compressed/raw guest image is deleted
     * again and reported through [IllegalArgumentException]. `performDetect` is
     * kept for source compatibility; it no longer bypasses validation.
     */
    @Synchronized
    fun importRom(
        input: InputStream,
        fileName: String,
        displayName: String = fileName,
        architecture: VmArchitecture = VmArchitecture.ARM64,
        @Suppress("UNUSED_PARAMETER") performDetect: Boolean = true
    ): ImportedRom {
        ensureDirs()
        val safeName = sanitizeFileName(fileName)
        require(safeName.isNotBlank()) { "fileName must not be blank" }
        val target = uniqueTarget(safeName)

        input.use { stream ->
            target.outputStream().use { output -> stream.copyTo(output, COPY_BUFFER) }
        }

        val detected = try {
            ImageFileValidator.validate(target, safeName)
        } catch (error: IllegalArgumentException) {
            target.delete()
            throw error
        }
        val rom = ImportedRom(
            id = UUID.randomUUID().toString(),
            displayName = displayName.ifBlank { safeName },
            fileName = target.name,
            absolutePath = target.absolutePath,
            format = detected,
            sizeBytes = target.length(),
            architecture = architecture,
            importedAtEpochMs = clock()
        )
        saveAll(loadAll() + rom)
        return rom
    }

    /** Registers an image that the user already placed in `roms/images`. */
    @Synchronized
    fun registerExistingImage(
        file: File,
        displayName: String = file.name,
        architecture: VmArchitecture = VmArchitecture.ARM64
    ): ImportedRom {
        require(file.isFile) { "Not a file: ${file.absolutePath}" }
        ensureDirs()
        val target = if (file.parentFile == imagesDir) file else {
            file.copyTo(uniqueTarget(file.name), overwrite = false)
        }
        val detected = try {
            ImageFileValidator.validate(target, target.name)
        } catch (error: IllegalArgumentException) {
            // Only remove the copy we made; never delete a file the user placed
            // in the images directory themselves.
            if (target != file) target.delete()
            throw error
        }
        val rom = ImportedRom(
            id = UUID.randomUUID().toString(),
            displayName = displayName,
            fileName = target.name,
            absolutePath = target.absolutePath,
            format = detected,
            sizeBytes = target.length(),
            architecture = architecture,
            importedAtEpochMs = clock()
        )
        saveAll(loadAll() + rom)
        return rom
    }

    @Synchronized
    fun delete(id: String, deleteFile: Boolean = true): Boolean {
        val existing = loadAll()
        val rom = existing.firstOrNull { it.id == id } ?: return false
        saveAll(existing.filterNot { it.id == id })
        if (deleteFile) {
            val file = File(rom.absolutePath)
            if (file.isFile && file.parentFile?.canonicalFile == imagesDir.canonicalFile) {
                file.delete()
            }
        }
        return true
    }

    // --------------------------------------------------------------- helpers

    /**
     * Reads the first four bytes: QCOW2 magic means "qcow2", anything else is
     * treated as a flat raw image.
     */
    fun detectFormat(file: File): String {
        if (!file.isFile || file.length() < 4) return FORMAT_RAW
        return try {
            file.inputStream().use { stream ->
                val header = ByteArray(4)
                val read = stream.read(header)
                if (read == 4 && header.contentEquals(QCOW2_MAGIC)) FORMAT_QCOW2 else FORMAT_RAW
            }
        } catch (io: IOException) {
            FORMAT_RAW
        }
    }

    fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.map { ch ->
            when {
                ch.isLetterOrDigit() -> ch
                ch in "-_. " -> ch
                else -> '_'
            }
        }.joinToString("").trim()
        return cleaned.take(120)
    }

    private fun uniqueTarget(fileName: String): File {
        var candidate = File(imagesDir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(imagesDir, "$stem-$counter$ext")
            counter++
        }
        return candidate
    }
}
