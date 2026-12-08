package com.novavm.app

import com.novavm.app.data.RomRepository
import com.novavm.app.data.VmArchitecture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Regression cover for "any file is accepted as a ROM": a SAF picker with
 * any MIME type is fine, but the repository must validate the bytes it receives.
 */
class RomImportValidationTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun repository(): RomRepository = RomRepository(temp.newFolder("files"))

    private fun importFile(repo: RomRepository, file: File) {
        file.inputStream().use { repo.importRom(it, file.name) }
    }

    @Test
    fun `plain text file is rejected and leaves no image behind`() {
        val repo = repository()
        val source = temp.newFile("main.yml.txt")
        source.writeText("key: value\n")

        val error = assertThrows(IllegalArgumentException::class.java) { importFile(repo, source) }
        assertTrue(error.message.orEmpty().contains("Unsupported ROM file"))
        assertTrue(repo.imported().isEmpty())
        assertTrue(repo.imagesDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `large text file is still rejected without a disk extension`() {
        val repo = repository()
        val source = temp.newFile("notes.txt")
        source.writeBytes(ByteArray(2 * 1024 * 1024) { 'a'.toByte() })

        assertThrows(IllegalArgumentException::class.java) { importFile(repo, source) }
        assertTrue(repo.imported().isEmpty())
    }

    @Test
    fun `short file with a disk extension is rejected`() {
        val repo = repository()
        val source = temp.newFile("tiny.img")
        source.writeBytes(ByteArray(128))

        val error = assertThrows(IllegalArgumentException::class.java) { importFile(repo, source) }
        assertTrue(error.message.orEmpty().contains("too small"))
        assertTrue(repo.imported().isEmpty())
    }

    @Test
    fun `qcow2 header is accepted as a qcow2 rom`() {
        val repo = repository()
        val source = temp.newFile("disk.qcow2")
        val bytes = ByteArray(64 * 1024)
        RomRepository.QCOW2_MAGIC.copyInto(bytes)
        source.writeBytes(bytes)

        val rom = run { importFile(repo, source); repo.imported().single() }
        assertEquals("qcow2", rom.format)
        assertEquals(VmArchitecture.ARM64, rom.architecture)
        assertEquals(1, repo.imported().size)
    }

    @Test
    fun `iso9660 volume magic is accepted even without an iso extension`() {
        val repo = repository()
        val source = temp.newFile("image.bin")
        // 0x8001 is past the 32 KiB mark, so leave room for the magic itself.
        val bytes = ByteArray(32 * 1024 + 16)
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0x8001)
        source.writeBytes(bytes)

        val rom = run { importFile(repo, source); repo.imported().single() }
        assertEquals("raw", rom.format)
    }

    @Test
    fun `headerless raw disk needs a known extension and a realistic size`() {
        val repo = repository()
        val source = temp.newFile("ubuntu.img")
        source.writeBytes(ByteArray(1024 * 1024 + 16))

        val rom = run { importFile(repo, source); repo.imported().single() }
        assertEquals("raw", rom.format)
    }

    @Test
    fun `compressed image must match its compression magic`() {
        val repo = repository()
        val valid = temp.newFile("system.img.xz")
        valid.writeBytes(byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00) + ByteArray(64))
        importFile(repo, valid)
        assertEquals(1, repo.imported().size)

        val fake = temp.newFile("fake.img.xz")
        fake.writeBytes(ByteArray(1024))
        assertThrows(IllegalArgumentException::class.java) { importFile(repo, fake) }
        assertEquals(1, repo.imported().size)
    }

    @Test
    fun `registerExistingImage rejects a text file too`() {
        val repo = repository()
        val source = temp.newFile("readme.txt")
        source.writeText("not an image")

        assertThrows(IllegalArgumentException::class.java) {
            repo.registerExistingImage(source)
        }
        assertTrue(repo.imported().isEmpty())
    }
}
