package com.novavm.app

import com.novavm.app.engine.DiscoveredRuntimeFile
import com.novavm.app.engine.RuntimeAssetKind
import com.novavm.app.engine.RuntimeCatalog
import com.novavm.app.engine.RuntimeSetupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure JVM tests for [RuntimeCatalog] and the local directory scanner [RuntimeCatalog.scanDirectoriesForRuntime].
 *
 * No network access is performed; these tests verify catalog consistency and exercise directory
 * scanning inside a [TemporaryFolder].
 */
class RuntimeCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ---------------------------------------------------------------- Fixtures

    /** Valid ELF header: 0x7F 'E' 'L' 'F' + padding. */
    private val elfBytes: ByteArray
        get() = byteArrayOf(
            0x7F,
            'E'.code.toByte(),
            'L'.code.toByte(),
            'F'.code.toByte()
        ) + ByteArray(60) { index -> index.toByte() }

    /** Clearly non-ELF payload (PE MZ header). */
    private val garbageBytes: ByteArray
        get() = byteArrayOf(0x4D, 0x5A, 0x00, 0x00) + ByteArray(32)

    /** Firmware payload: does not need to be ELF, just non-empty. */
    private val firmwareBytes: ByteArray
        get() = ByteArray(128) { 0x5A.toByte() }

    // ------------------------------------------------------- Item validation

    @Test
    fun `items is not empty and every id is non blank and unique`() {
        assertTrue("Runtime catalog must not be empty", RuntimeCatalog.items.isNotEmpty())

        val ids = RuntimeCatalog.items.map { it.id }
        ids.forEach { id ->
            assertTrue("id must not be blank: '$id'", id.isNotBlank())
            // id is used as a temporary download filename and state key, so keep it safe.
            assertTrue("id may only contain lowercase letters, digits, and hyphens: '$id'", id.matches(LOWERCASE_ID))
        }
        assertEquals("Duplicate IDs found: $ids", ids.size.toLong(), ids.toSet().size.toLong())
    }

    @Test
    fun `every item has a usable name version and description`() {
        RuntimeCatalog.items.forEach { item ->
            assertTrue("${item.id} name must not be blank", item.name.isNotBlank())
            assertTrue("${item.id} version must not be blank", item.version.isNotBlank())
            assertTrue("${item.id} description must not be blank", item.description.isNotBlank())
            assertTrue("${item.id} approxSizeMb must be positive", item.approxSizeMb > 0)
            assertEquals(
                "${item.id} approxSizeLabel should match approxSizeMb",
                "${item.approxSizeMb} MB",
                item.approxSizeLabel
            )
        }
    }

    @Test
    fun `target file names are whitelisted unless the item is an archive`() {
        RuntimeCatalog.items.forEach { item ->
            assertFalse("${item.id} targetFileName must not be blank", item.targetFileName.isBlank())
            assertEquals(
                "${item.id} targetFileName must be a basename without path separators",
                item.targetFileName,
                item.targetFileName.substringAfterLast('/').substringAfterLast('\\')
            )

            if (item.isArchive) {
                assertTrue(
                    "${item.id} is an archive and must carry a container extension (.zip / .deb): ${item.targetFileName}",
                    item.targetFileName.endsWith(".zip") || item.targetFileName.endsWith(".deb")
                )
                assertTrue("${item.id} should be marked as isBundle", item.isBundle)
            } else {
                assertTrue(
                    "${item.id} single-file asset must be in RuntimeSetupManager.ALLOWED_NAMES: " +
                        item.targetFileName,
                    item.targetFileName in RuntimeSetupManager.ALLOWED_NAMES
                )
                assertFalse("${item.id} should not be marked as isBundle", item.isBundle)
            }
        }
    }

    @Test
    fun `download urls and mirrors are well formed https links`() {
        RuntimeCatalog.items.forEach { item ->
            assertValidHttpsUrl(item.id, "downloadUrl", item.downloadUrl)

            if (item.mirrorUrl.isNotBlank()) {
                assertValidHttpsUrl(item.id, "mirrorUrl", item.mirrorUrl)
                assertTrue("${item.id} hasMirror should be true when mirrorUrl is set", item.hasMirror)
            } else {
                assertFalse("${item.id} hasMirror should be false when mirrorUrl is blank", item.hasMirror)
            }
        }
    }

    @Test
    fun `catalog exposes the curated firmware and arm64 runtime entries`() {
        val firmware = RuntimeCatalog.itemById("uefi-edk2-aarch64")
        assertNotNull("Missing UEFI firmware entry", firmware)
        requireNotNull(firmware)
        assertEquals(RuntimeAssetKind.UEFI_FIRMWARE, firmware.kind)
        assertEquals(RuntimeSetupManager.UEFI_AARCH64, firmware.targetFileName)
        assertTrue("Primary link should be a directly importable .fd", firmware.downloadUrl.endsWith(".fd"))
        assertTrue("Firmware should provide a .bz2 fallback mirror", firmware.mirrorUrl.endsWith(".bz2"))

        val runtime = RuntimeCatalog.itemById("termux-qemu-aarch64")
        assertNotNull("Missing ARM64 runtime package entry", runtime)
        requireNotNull(runtime)
        assertEquals(RuntimeAssetKind.RUNTIME_BUNDLE, runtime.kind)
        assertTrue("Runtime package requires extraction", runtime.isArchive)
        assertTrue("Primary link should be an extractable .deb", runtime.downloadUrl.endsWith(".deb"))
        listOf("qemu-system-aarch64", "qemu-system-x86_64", "qemu-img").forEach { binary ->
            assertTrue("Description should mention $binary", runtime.description.contains(binary))
        }

        val x86 = RuntimeCatalog.itemById("termux-qemu-x86-64")
        assertNotNull("Missing x86_64 runtime package entry", x86)
        requireNotNull(x86)
        assertEquals(RuntimeAssetKind.RUNTIME_BUNDLE, x86.kind)
        assertTrue("x86_64 package also requires extraction", x86.isArchive)
        assertTrue("Primary link should be an extractable .deb", x86.downloadUrl.endsWith(".deb"))
        assertTrue("Description should mention qemu-system-x86_64", x86.description.contains("qemu-system-x86_64"))

        // Retired dead-link entries (404 vectras zip, outdated 8.2.0 deb) must stay removed.
        assertNull(RuntimeCatalog.itemById("vectras-qemu-arm64"))
        assertNull(RuntimeCatalog.itemById("termux-qemu-guide"))

        // Unknown IDs return null without throwing.
        assertNull(RuntimeCatalog.itemById("no-such-runtime"))
        assertNull(RuntimeCatalog.itemById(""))
    }

    @Test
    fun `catalog never points at the retired dead links`() {
        val urls = RuntimeCatalog.items.flatMap { listOf(it.downloadUrl, it.mirrorUrl) }
        urls.filter { it.isNotBlank() }.forEach { url ->
            assertFalse("Still referencing dead Vectras zip: $url", url.contains("vectras-qemu-arm64.zip"))
            assertFalse("Still referencing retired 8.2.0 deb: $url", url.contains("8.2.0"))
        }
    }

    @Test
    fun `downloadItems mirrors items and the size total matches`() {
        assertEquals(RuntimeCatalog.items, RuntimeCatalog.downloadItems)
        assertEquals(
            RuntimeCatalog.items.sumOf { it.approxSizeMb }.toLong(),
            RuntimeCatalog.totalApproxSizeMb.toLong()
        )
    }

    @Test
    fun `kindLabel returns readable labels for every kind`() {
        val labels = RuntimeAssetKind.values().map { kind ->
            val label = RuntimeCatalog.kindLabel(kind)
            assertTrue("$kind label must not be blank", label.isNotBlank())
            label
        }
        assertEquals(RuntimeAssetKind.values().size, labels.toSet().size)
    }

    @Test
    fun `termux install guide lists the exact package commands`() {
        val guide = RuntimeCatalog.termuxInstallGuide

        assertTrue(guide.isNotBlank())
        assertTrue(
            "Guide must include the exact pkg install command",
            guide.contains(
                "pkg install qemu-system-aarch64-headless qemu-system-x86-64-headless qemu-utils"
            )
        )
        assertTrue(guide.contains("qemu-system-aarch64"))
        assertTrue(guide.contains("qemu-system-x86_64"))
        assertTrue(guide.contains("qemu-img"))
        assertTrue("Guide should mention no root required", guide.contains("root"))
    }

    // ------------------------------------------------------ Local directory scanning

    @Test
    fun `scanDirectoriesForRuntime finds elf binaries and firmware in a plain directory`() {
        val download = tempFolder.newFolder("Download")
        File(download, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        File(download, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(download))

        assertEquals(2L, found.size.toLong())
        assertEquals(
            listOf(RuntimeSetupManager.QEMU_AARCH64, RuntimeSetupManager.UEFI_AARCH64).sorted(),
            found.map { it.targetName }
        )

        val qemu = found.first { it.targetName == RuntimeSetupManager.QEMU_AARCH64 }
        assertTrue("qemu should be recognized as executable", qemu.isExecutable)
        assertEquals(elfBytes.size.toLong(), qemu.sizeBytes)
        assertEquals(File(download, RuntimeSetupManager.QEMU_AARCH64), qemu.file)
        assertTrue("qemu file should be valid ELF", RuntimeSetupManager(download).isValidElfBinary(qemu.file))

        val firmware = found.first { it.targetName == RuntimeSetupManager.UEFI_AARCH64 }
        assertFalse("Firmware should not be marked executable", firmware.isExecutable)
        assertEquals(firmwareBytes.size.toLong(), firmware.sizeBytes)
    }

    @Test
    fun `scanDirectoriesForRuntime ignores non elf garbage empty files and unrelated names`() {
        val dir = tempFolder.newFolder("mixed")
        // Allowlisted filename but not a valid ELF — must be skipped.
        File(dir, RuntimeSetupManager.QEMU_X86_64).writeBytes(garbageBytes)
        // Allowlisted filename but empty — must be skipped.
        File(dir, RuntimeSetupManager.QEMU_IMG).writeBytes(ByteArray(0))
        // Valid firmware (only requires non-empty) — must be kept.
        File(dir, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)
        // Files outside the allowlist are ignored.
        File(dir, "README.txt").writeText("unrelated file")
        File(dir, "qemu-system-aarch64.exe").writeBytes(elfBytes)
        File(dir, "qemu-system-riscv64").writeBytes(elfBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(dir))

        assertEquals(1L, found.size.toLong())
        assertEquals(RuntimeSetupManager.UEFI_AARCH64, found.first().targetName)
    }

    @Test
    fun `scanDirectoriesForRuntime tolerates missing and duplicate directories`() {
        val missing = File(tempFolder.root, "definitely-not-here")
        assertFalse(missing.exists())

        // Missing, duplicate, or regular-file entries must not throw.
        val present = tempFolder.newFolder("present")
        File(present, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        val notADirectory = tempFolder.newFile("not-a-dir.txt")

        val found = RuntimeCatalog.scanDirectoriesForRuntime(
            listOf(missing, present, present, notADirectory)
        )

        assertEquals(1L, found.size.toLong())
        assertEquals(RuntimeSetupManager.QEMU_AARCH64, found.first().targetName)
        assertTrue(RuntimeCatalog.scanDirectoriesForRuntime(emptyList()).isEmpty())
    }

    @Test
    fun `scanDirectoriesForRuntime looks a couple of levels down without walking forever`() {
        val root = tempFolder.newFolder("root")
        val nested = File(root, "qemu/bin").apply { mkdirs() }
        File(nested, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(root))

        assertTrue(
            "Subdirectories within depth ${RuntimeCatalog.MAX_SCAN_DEPTH} should be scanned",
            found.any { it.targetName == RuntimeSetupManager.QEMU_AARCH64 }
        )
    }

    @Test
    fun `scanDirectoriesForRuntime keeps the largest duplicate and sorts by target name`() {
        val a = tempFolder.newFolder("a")
        val b = tempFolder.newFolder("b")
        File(a, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        File(b, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes + ByteArray(512))
        File(a, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(a, b))

        assertEquals(2L, found.size.toLong())
        assertEquals(
            "Results should be sorted by targetName",
            found.map { it.targetName }.sorted(),
            found.map { it.targetName }
        )
        val qemu = found.first { it.targetName == RuntimeSetupManager.QEMU_AARCH64 }
        assertEquals("Larger copy should win among duplicates", (elfBytes.size + 512).toLong(), qemu.sizeBytes)
        assertEquals(File(b, RuntimeSetupManager.QEMU_AARCH64), qemu.file)
    }

    @Test
    fun `scan limits are sane and honoured`() {
        // Caps must stay reasonably small so the UI is never flooded by thousands of results.
        assertTrue(RuntimeCatalog.MAX_SCAN_RESULTS in 1..256)
        assertTrue(RuntimeCatalog.MAX_SCAN_DEPTH >= 1)

        val dir = tempFolder.newFolder("capped")
        File(dir, RuntimeSetupManager.QEMU_AARCH64).writeBytes(elfBytes)
        File(dir, RuntimeSetupManager.UEFI_AARCH64).writeBytes(firmwareBytes)

        val found = RuntimeCatalog.scanDirectoriesForRuntime(listOf(dir))
        assertTrue(found.size <= RuntimeCatalog.MAX_SCAN_RESULTS)
    }

    @Test
    fun `DiscoveredRuntimeFile reports size labels and executable flag`() {
        val elfFile = File(tempFolder.newFolder("meta"), RuntimeSetupManager.QEMU_IMG)
            .apply { writeBytes(elfBytes) }

        val executable = DiscoveredRuntimeFile(elfFile, RuntimeSetupManager.QEMU_IMG, 512L)
        assertTrue(executable.isExecutable)
        assertEquals("512 B", executable.sizeLabel)

        val megabyte =
            DiscoveredRuntimeFile(elfFile, RuntimeSetupManager.UEFI_AARCH64, 2L * 1024L * 1024L)
        assertFalse(megabyte.isExecutable)
        assertEquals("2 MB", megabyte.sizeLabel)
    }

    // ------------------------------------------------------------- helpers

    private fun assertValidHttpsUrl(itemId: String, field: String, url: String) {
        assertTrue("$itemId $field must not be blank", url.isNotBlank())
        assertTrue("$itemId $field must be a direct https URL: $url", url.startsWith("https://"))
        assertFalse("$itemId $field must not contain whitespace: $url", url.any { it.isWhitespace() })
        assertTrue("$itemId $field is too short to be a full URL: $url", url.length > "https://".length + 3)
        assertTrue(
            "$itemId $field should contain a hostname: $url",
            url.substringAfter("https://").contains('.')
        )
        assertFalse("$itemId $field must not be a directory path: $url", url.endsWith("/"))
    }

    private companion object {
        /** ID composed of lowercase letters, digits, and hyphens. */
        val LOWERCASE_ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    }
}
