package com.novavm.app.engine

import java.io.File

/**
 * Kind of runtime asset: the two QEMU emulators, UEFI firmware, and runtime bundles packaging multiple binaries.
 */
enum class RuntimeAssetKind { QEMU_AARCH64, QEMU_X86_64, UEFI_FIRMWARE, RUNTIME_BUNDLE }

/**
 * A downloadable runtime asset entry.
 *
 * [targetFileName] is the file name written to disk: single-file assets must match
 * [RuntimeSetupManager.ALLOWED_NAMES]; archives with [isArchive] = `true` are passed to
 * [RuntimeSetupManager.importRuntimeArchive] to extract entries selectively, so the archive
 * name itself can be arbitrary (entries inside are still allowlist-filtered).
 */
data class RuntimePackageItem(
    val id: String,
    val name: String,
    val version: String,
    val kind: RuntimeAssetKind,
    val targetFileName: String,
    val description: String,
    val downloadUrl: String,
    val mirrorUrl: String = "",
    val approxSizeMb: Int,
    val isArchive: Boolean = false
) {

    /** Whether this item is a compressed runtime bundle requiring extraction. */
    val isBundle: Boolean
        get() = isArchive

    /** Human-readable approximate size label for the UI. */
    val approxSizeLabel: String
        get() = "$approxSizeMb MB"

    /** Whether a fallback mirror URL is configured. */
    val hasMirror: Boolean
        get() = mirrorUrl.isNotBlank()
}

/**
 * A candidate runtime component discovered while scanning local directories.
 *
 * [targetName] is the file's basename and can be passed directly to [RuntimeSetupManager.importBinary].
 */
data class DiscoveredRuntimeFile(
    val file: File,
    val targetName: String,
    val sizeBytes: Long
) {

    /** Whether this file is an executable binary (otherwise treated as firmware). */
    val isExecutable: Boolean
        get() = targetName in RuntimeSetupManager.EXECUTABLE_NAMES

    /** Human-readable file size label for the UI. */
    val sizeLabel: String
        get() = when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> "${sizeBytes / (1024L * 1024L)} MB"
        }
}

/**
 * Curated runtime asset catalog and scanner for locally available binaries.
 *
 * Downloaded files are written by [RuntimeSetupManager] into:
 * ```
 * <rootDir>/runtime/
 *   bin/        qemu-system-aarch64 / qemu-system-x86_64 / qemu-img
 *   firmware/   edk2-aarch64-code.fd
 * ```
 *
 * Intentionally Android-independent: all URLs, descriptions, and scanning logic are pure JVM
 * so unit tests can run directly against temporary directories.
 */
object RuntimeCatalog {

    // ------------------------------------------------------------ Catalog data

    /**
     * Curated list of runtime and firmware packages.
     *
     * Order matches UI display order: firmware first (small download, immediately marks
     * firmware as ready), followed by full runtime bundles.
     */
    val items: List<RuntimePackageItem> = listOf(
        RuntimePackageItem(
            id = "uefi-edk2-aarch64",
            name = "UEFI ARM64 Boot Firmware",
            version = "EDK2 nightly (AArch64 QEMU_EFI)",
            kind = RuntimeAssetKind.UEFI_FIRMWARE,
            targetFileName = RuntimeSetupManager.UEFI_AARCH64,
            description = "Required UEFI firmware (EDK2) for AArch64 VMs to reach the boot screen. " +
                "After download, the runtime installer writes it to runtime/firmware/edk2-aarch64-code.fd; " +
                "without it, ARM64 VMs stay on a black screen and cannot load a kernel. " +
                "The primary link is a directly importable .fd binary (~2 MB, edk2-nightly daily build); " +
                "the mirror is the bz2-compressed version from the official QEMU repo, which must be decompressed before import.",
            downloadUrl = "https://retrage.github.io/edk2-nightly/bin/RELEASEAARCH64_QEMU_EFI.fd",
            mirrorUrl = "https://raw.githubusercontent.com/qemu/qemu/master/pc-bios/edk2-aarch64-code.fd.bz2",
            approxSizeMb = 2,
            isArchive = false
        ),
        RuntimePackageItem(
            id = "termux-qemu-aarch64",
            name = "Termux QEMU ARM64 (Full / Non-Headless)",
            version = "qemu-system-aarch64 11.1.4 (termux-x11)",
            kind = RuntimeAssetKind.RUNTIME_BUNDLE,
            targetFileName = "qemu-system-aarch64.deb",
            description = "Official Termux X11 full (non-headless) qemu-system-aarch64 package with SDL2, GTK3, VirGL, and SPICE display support. " +
                "Extracting it provides the qemu-system-aarch64 ELF executable under usr/bin, " +
                "which the runtime installer writes to runtime/bin/ and marks executable. ~34 MB.",
            downloadUrl = "https://packages.termux.dev/apt/termux-x11/pool/main/q/qemu-system-aarch64/qemu-system-aarch64_1%3a11.1.4_aarch64.deb",
            mirrorUrl = "https://mirrors.ustc.edu.cn/termux/apt/termux-x11/pool/main/q/qemu-system-aarch64/qemu-system-aarch64_1%3a11.1.4_aarch64.deb",
            approxSizeMb = 34,
            isArchive = true
        ),
        RuntimePackageItem(
            id = "termux-qemu-common",
            name = "Termux QEMU Common & BIOS",
            version = "qemu-common 11.1.4",
            kind = RuntimeAssetKind.RUNTIME_BUNDLE,
            targetFileName = "qemu-common.deb",
            description = "Shared QEMU ROMs, keymaps, and BIOS firmware required by non-headless qemu-system-aarch64.",
            downloadUrl = "https://packages.termux.dev/apt/termux-main/pool/main/q/qemu-common/qemu-common_1%3a11.1.4_aarch64.deb",
            mirrorUrl = "https://mirrors.ustc.edu.cn/termux/apt/termux-main/pool/main/q/qemu-common/qemu-common_1%3a11.1.4_aarch64.deb",
            approxSizeMb = 12,
            isArchive = true
        ),
        RuntimePackageItem(
            id = "termux-qemu-utils",
            name = "Termux QEMU Utils (qemu-img)",
            version = "qemu-utils 11.1.4",
            kind = RuntimeAssetKind.RUNTIME_BUNDLE,
            targetFileName = "qemu-utils.deb",
            description = "Official Termux qemu-utils package providing qemu-img for creating, resizing, and snapshotting qcow2 virtual disks.",
            downloadUrl = "https://packages.termux.dev/apt/termux-main/pool/main/q/qemu-utils/qemu-utils_1%3a11.1.4_aarch64.deb",
            mirrorUrl = "https://mirrors.ustc.edu.cn/termux/apt/termux-main/pool/main/q/qemu-utils/qemu-utils_1%3a11.1.4_aarch64.deb",
            approxSizeMb = 4,
            isArchive = true
        ),
        RuntimePackageItem(
            id = "termux-qemu-x86-64",
            name = "Termux QEMU x86_64 (Full / Non-Headless)",
            version = "qemu-system-x86-64 11.1.4 (termux-x11)",
            kind = RuntimeAssetKind.RUNTIME_BUNDLE,
            targetFileName = "qemu-system-x86-64.deb",
            description = "Official Termux X11 full (non-headless) qemu-system-x86-64 package with SDL2, GTK3, VirGL, and SPICE display support. " +
                "Extracting it provides the qemu-system-x86_64 ELF binary under usr/bin required for x86_64 guests. ~32 MB.",
            downloadUrl = "https://packages.termux.dev/apt/termux-x11/pool/main/q/qemu-system-x86-64/qemu-system-x86-64_1%3a11.1.4_aarch64.deb",
            mirrorUrl = "https://mirrors.ustc.edu.cn/termux/apt/termux-x11/pool/main/q/qemu-system-x86-64/qemu-system-x86-64_1%3a11.1.4_aarch64.deb",
            approxSizeMb = 32,
            isArchive = true
        )
    )

    /**
     * Step-by-step guide for manually copying binaries from Termux, displayed verbatim in monospace.
     */
    val termuxInstallGuide: String = """
        # 1. Install full (non-headless) QEMU packages from Termux X11 repo
        pkg update && pkg install x11-repo
        pkg install qemu-system-aarch64 qemu-system-x86-64 qemu-utils

        # 2. Verify all three binaries are present
        ls -l ${'$'}PREFIX/bin/qemu-system-aarch64 \
              ${'$'}PREFIX/bin/qemu-system-x86_64 \
              ${'$'}PREFIX/bin/qemu-img

        # 3. Copy to shared storage for in-app import
        cp ${'$'}PREFIX/bin/qemu-system-aarch64 \
           ${'$'}PREFIX/bin/qemu-system-x86_64 \
           ${'$'}PREFIX/bin/qemu-img /sdcard/Download/

        # 4. Return to NovaVM: Runtime Setup -> Scan Downloads -> Import
        #    The app verifies ELF headers and copies files into runtime/bin/
    """.trimIndent()

    // -------------------------------------------------------------- Queries

    /** Look up a catalog entry by its id. */
    fun itemById(id: String): RuntimePackageItem? = items.firstOrNull { it.id == id }

    /** All downloadable entries (currently identical to [items], retained for semantic clarity). */
    val downloadItems: List<RuntimePackageItem>
        get() = items

    /** Total approximate download size in MB, used for the "Download All" prompt. */
    val totalApproxSizeMb: Int
        get() = items.sumOf { it.approxSizeMb }

    /** Display label for a [RuntimeAssetKind]. */
    fun kindLabel(kind: RuntimeAssetKind): String = when (kind) {
        RuntimeAssetKind.QEMU_AARCH64 -> "QEMU ARM64 Emulator"
        RuntimeAssetKind.QEMU_X86_64 -> "QEMU x86_64 Emulator"
        RuntimeAssetKind.UEFI_FIRMWARE -> "UEFI Firmware"
        RuntimeAssetKind.RUNTIME_BUNDLE -> "Runtime Bundle"
    }

    // -------------------------------------------------------------- Scanning

    /** Maximum candidates returned per scan to avoid flooding the UI from large download folders. */
    const val MAX_SCAN_RESULTS: Int = 32

    /**
     * Maximum recursion depth per search directory.
     *
     * 1 = directory itself only; 3 = directory + two levels of subdirectories
     * (enough to cover unpacked layouts like `Download/qemu/bin/`).
     */
    const val MAX_SCAN_DEPTH: Int = 3

    /**
     * Verification-only [RuntimeSetupManager] instance.
     *
     * Used solely for [RuntimeSetupManager.isValidElfBinary] to inspect header magic bytes;
     * never creates directories or touches files under rootDir.
     */
    private val elfVerifier: RuntimeSetupManager by lazy {
        val probeRoot = File(System.getProperty("java.io.tmpdir") ?: ".", "novavm-elf-probe")
        RuntimeSetupManager(probeRoot)
    }

    /**
     * Scans the given directories for existing runtime components.
     *
     * Typical search paths: `/sdcard/Download`, `/data/data/com.termux/files/usr/bin`,
     * app external files directory, or user-selected folders.
     *
     * Contract:
     * - Missing or unreadable directories (`listFiles()` returns null or throws) are silently skipped;
     * - Only file names in [RuntimeSetupManager.ALLOWED_NAMES] are recognized;
     * - Executables must pass ELF header validation; firmware only needs to be non-empty;
     * - Duplicate names keep the largest file (most likely the complete copy);
     * - Results are sorted by [DiscoveredRuntimeFile.targetName], capped at [MAX_SCAN_RESULTS].
     *
     * @param searchDirs Directories to scan; duplicates, missing, or unreadable paths are allowed.
     */
    fun scanDirectoriesForRuntime(searchDirs: List<File>): List<DiscoveredRuntimeFile> {
        val found = LinkedHashMap<String, DiscoveredRuntimeFile>()
        val visitedDirs = HashSet<String>()

        searchDirs.forEach { root ->
            val pending = ArrayDeque<Pair<File, Int>>()
            pending.addLast(root to 1)

            while (pending.isNotEmpty() && found.size < MAX_SCAN_RESULTS) {
                val (dir, depth) = pending.removeFirst()
                if (!visitedDirs.add(canonicalKey(dir, dir.absolutePath))) continue
                if (!isReadableDirectory(dir)) continue

                val children = listFilesOrEmpty(dir).sortedBy { it.name }

                children.forEach { child ->
                    if (found.size >= MAX_SCAN_RESULTS) return@forEach
                    val name = child.name
                    if (name !in RuntimeSetupManager.ALLOWED_NAMES) {
                        // Subdirectories may still contain assets; keep descending while under the depth limit.
                        if (depth < MAX_SCAN_DEPTH && isReadableDirectory(child)) {
                            pending.addLast(child to depth + 1)
                        }
                        return@forEach
                    }
                    val candidate = runCatching { buildCandidate(child) }.getOrNull() ?: return@forEach
                    val existing = found[candidate.targetName]
                    if (existing == null || candidate.sizeBytes > existing.sizeBytes) {
                        found[candidate.targetName] = candidate
                    }
                }
            }
        }

        return found.values.sortedBy { it.targetName }
    }

    // ------------------------------------------------------------- helpers

    /** Validates a single file and wraps it as a [DiscoveredRuntimeFile] if usable. */
    private fun buildCandidate(file: File): DiscoveredRuntimeFile? {
        val name = file.name
        if (name !in RuntimeSetupManager.ALLOWED_NAMES) return null
        if (!file.isFile || !file.canRead()) return null

        val size = file.length()
        if (size <= 0L) return null

        // Firmware only needs to be non-empty; QEMU binaries must be valid ELF files.
        if (name in RuntimeSetupManager.EXECUTABLE_NAMES && !elfVerifier.isValidElfBinary(file)) {
            return null
        }
        return DiscoveredRuntimeFile(file = file, targetName = name, sizeBytes = size)
    }

    private fun isReadableDirectory(dir: File): Boolean =
        runCatching { dir.isDirectory && dir.canRead() }.getOrDefault(false)

    /** Returns an empty list on permission or I/O errors so the caller skips the directory. */
    private fun listFilesOrEmpty(dir: File): List<File> =
        runCatching { dir.listFiles()?.toList() }.getOrNull().orEmpty()

    private fun canonicalKey(file: File, fallback: String): String =
        runCatching { file.canonicalPath }.getOrDefault(fallback)
}
