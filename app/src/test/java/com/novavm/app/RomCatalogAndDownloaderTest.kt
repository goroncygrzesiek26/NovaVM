package com.novavm.app

import com.novavm.app.data.RomCatalogItem
import com.novavm.app.data.RomDownloader
import com.novavm.app.data.RomRepository
import com.novavm.app.data.VmArchitecture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure JVM tests for the built-in ROM catalog and downloader helpers (no network access).
 *
 * Catalog assertions verify that every entry resolves to a real binary file: no directory URLs,
 * no blank file names, and no duplicate IDs; downloader assertions verify that HTML responses
 * are cleanly rejected.
 */
class RomCatalogAndDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val catalog: List<RomCatalogItem> = RomRepository.builtInCatalog()

    // ------------------------------------------------------------ Catalog coverage

    @Test
    fun `catalog ships at least fifteen entries`() {
        assertTrue("Too few catalog entries: ${catalog.size}", catalog.size >= 15)
    }

    @Test
    fun `catalog covers the three categories with both architectures`() {
        val categories = catalog.map { it.category }.toSet()
        assertTrue("Missing 'Android' category", categories.contains("Android"))
        assertTrue("Missing 'Lightweight Linux' category", categories.contains("Lightweight Linux"))
        assertTrue("Missing 'Dev & Security' category", categories.contains("Dev & Security"))

        val architectures = catalog.map { it.architecture }.toSet()
        assertTrue("Missing ARM64 entries", architectures.contains(VmArchitecture.ARM64))
        assertTrue("Missing X86_64 entries", architectures.contains(VmArchitecture.X86_64))
    }

    @Test
    fun `catalog gives every category at least two entries`() {
        val byCategory = catalog.groupBy { it.category }
        listOf("Android", "Lightweight Linux", "Dev & Security").forEach { category ->
            val size = byCategory[category]?.size ?: 0
            assertTrue("Category '$category' has too few entries: $size", size >= 2)
        }
    }

    @Test
    fun `catalog ids are unique`() {
        val ids = catalog.map { it.id }
        assertEquals("Duplicate IDs found", ids.size, ids.toSet().size)
    }

    @Test
    fun `catalog entries all declare a usable file name`() {
        catalog.forEach { item ->
            assertTrue("${item.id} is missing fileName", item.fileName.isNotBlank())
            assertFalse("${item.id} fileName is a directory", item.fileName.endsWith("/"))
            assertTrue("${item.id} fileName has no extension: ${item.fileName}", item.fileName.contains('.'))
            assertFalse("${item.id} fileName contains path separator", item.fileName.contains('/'))
        }
    }

    // -------------------------------------------------------- Download URL validity

    @Test
    fun `every download url points at a file not an html directory page`() {
        catalog.forEach { item ->
            val url = item.downloadUrl
            assertTrue(
                "${item.id} is not an absolute URL: $url",
                url.startsWith("http://") || url.startsWith("https://")
            )
            assertFalse("${item.id} points to a directory (ends with /): $url", url.endsWith("/"))

            val lastSegment = url.substringAfterLast('/')
            val looksLikeFile =
                lastSegment.contains('.') || lastSegment.equals("download", ignoreCase = true)
            assertTrue("${item.id} trailing segment does not look like a file: $url", looksLikeFile)
        }
    }

    @Test
    fun `mirror urls are optional but never directory pages`() {
        catalog.forEach { item ->
            val mirror = item.mirrorUrl
            if (mirror.isBlank()) return@forEach
            assertTrue(
                "${item.id} mirror URL is not absolute: $mirror",
                mirror.startsWith("http://") || mirror.startsWith("https://")
            )
            assertFalse("${item.id} mirror URL ends with /: $mirror", mirror.endsWith("/"))
            assertTrue("${item.id} mirror URL duplicates downloadUrl", mirror != item.downloadUrl)
        }
    }

    @Test
    fun `catalog no longer leans on tuna and prefers live mirrors`() {
        catalog.forEach { item ->
            val urls = listOf(item.downloadUrl, item.mirrorUrl) + item.extraMirrors
            urls.filter { it.isNotBlank() }.forEach { url ->
                // Tsinghua TUNA returns 403 for many egress IPs; replaced with official CDNs / Aliyun / USTC.
                assertFalse(
                    "${item.id} still uses TUNA mirror that returns 403: $url",
                    url.contains("tuna.tsinghua.edu.cn")
                )
            }
        }

        // Downloads must still succeed if the primary link fails: require enough entries with mirrors.
        val withMirror = catalog.count { it.mirrorUrl.isNotBlank() || it.extraMirrors.isNotEmpty() }
        assertTrue(
            "Too few entries with fallback mirrors: $withMirror/${catalog.size}",
            withMirror >= 5
        )
    }

    @Test
    fun `catalog extra mirrors are absolute non directory urls`() {
        catalog.forEach { item ->
            item.extraMirrors.forEach { url ->
                assertTrue(
                    "${item.id} extra mirror is not absolute: $url",
                    url.startsWith("http://") || url.startsWith("https://")
                )
                assertFalse("${item.id} extra mirror ends with /: $url", url.endsWith("/"))
                assertTrue("${item.id} extra mirror duplicates downloadUrl: $url", url != item.downloadUrl)
                assertTrue("${item.id} extra mirror duplicates mirrorUrl: $url", url != item.mirrorUrl)
            }
        }
    }

    @Test
    fun `catalog metadata stays display friendly`() {
        catalog.forEach { item ->
            assertTrue("${item.id} is missing name", item.name.isNotBlank())
            assertTrue("${item.id} is missing version", item.version.isNotBlank())
            assertTrue("${item.id} is missing description", item.description.isNotBlank())
            assertTrue("${item.id} is missing sourceUrl", item.sourceUrl.isNotBlank())
            assertTrue("${item.id} is missing license", item.license.isNotBlank())
            assertTrue("${item.id} has unreasonable size", item.approxSizeMb in 1L..10_000L)
        }
    }

    // ------------------------------------------------ Backward-compatible defaults for new fields

    @Test
    fun `new catalog fields fall back to backward compatible defaults`() {
        val legacy = RomCatalogItem(
            id = "legacy",
            name = "Legacy",
            version = "1",
            architecture = VmArchitecture.ARM64,
            category = "Android",
            description = "Legacy constructor",
            downloadUrl = "https://example.invalid/legacy.iso",
            sourceUrl = "https://example.invalid/",
            license = "MIT",
            approxSizeMb = 10
        )

        assertEquals("", legacy.mirrorUrl)
        assertEquals("", legacy.fileName)
        assertTrue(legacy.tags.isEmpty())
    }

    // ------------------------------------------------------ HTML response interception

    @Test
    fun `isHtmlContentType rejects html pages`() {
        assertTrue(RomDownloader.isHtmlContentType("text/html"))
        assertTrue(RomDownloader.isHtmlContentType("text/html; charset=utf-8"))
        assertTrue(RomDownloader.isHtmlContentType("TEXT/HTML;charset=UTF-8"))
        assertTrue(RomDownloader.isHtmlContentType("  text/html  "))
        assertTrue(RomDownloader.isHtmlContentType("application/xhtml+xml"))
    }

    @Test
    fun `isHtmlContentType accepts real binary content types`() {
        assertFalse(RomDownloader.isHtmlContentType(null))
        assertFalse(RomDownloader.isHtmlContentType(""))
        assertFalse(RomDownloader.isHtmlContentType("   "))
        assertFalse(RomDownloader.isHtmlContentType("application/octet-stream"))
        assertFalse(RomDownloader.isHtmlContentType("application/x-iso9660-image"))
        assertFalse(RomDownloader.isHtmlContentType("application/x-xz"))
        assertFalse(RomDownloader.isHtmlContentType("application/gzip"))
        assertFalse(RomDownloader.isHtmlContentType("image/png"))
        // Neighboring text types must not be rejected: plain text and XML are not HTML pages.
        assertFalse(RomDownloader.isHtmlContentType("text/plain"))
        assertFalse(RomDownloader.isHtmlContentType("text/xml"))
    }

    @Test
    fun `html error message is the documented text`() {
        assertEquals(
            "URL returned an HTML page instead of a binary image",
            RomDownloader.HTML_CONTENT_ERROR
        )
    }

    // ---------------------------------------------------------- Redirect resolution

    @Test
    fun `redirect status set covers the manual follow list`() {
        listOf(301, 302, 303, 307, 308).forEach { code ->
            assertTrue("$code should be treated as a redirect", RomDownloader.isRedirectStatus(code))
        }
        listOf(200, 206, 204, 304, 400, 403, 404, 500).forEach { code ->
            assertFalse("$code should not be treated as a redirect", RomDownloader.isRedirectStatus(code))
        }
        assertEquals(6, RomDownloader.MAX_REDIRECTS)
    }

    @Test
    fun `resolveRedirect handles absolute cross protocol and relative locations`() {
        val base = "https://sourceforge.net/projects/android-x86/files/Release%209.0/" +
            "android-x86_64-9.0-r2.iso/download"

        assertEquals(
            "https://mirrors.tuna.tsinghua.edu.cn/osdn/android-x86/Release%209.0/android-x86_64-9.0-r2.iso",
            RomDownloader.resolveRedirect(
                base,
                "https://mirrors.tuna.tsinghua.edu.cn/osdn/android-x86/Release%209.0/android-x86_64-9.0-r2.iso"
            )
        )
        assertEquals(
            "http://tinycorelinux.net/15.x/x86_64/release/CorePure64-15.0.iso",
            RomDownloader.resolveRedirect(
                base,
                "http://tinycorelinux.net/15.x/x86_64/release/CorePure64-15.0.iso"
            )
        )
        assertEquals(
            "https://downloads.sourceforge.net/project/android-x86/Release%209.0/" +
                "android-x86_64-9.0-r2.iso",
            RomDownloader.resolveRedirect(
                base,
                "//downloads.sourceforge.net/project/android-x86/Release%209.0/" +
                    "android-x86_64-9.0-r2.iso"
            )
        )
        assertEquals(
            // RFC 3986: a relative path replaces the last segment of base ("download"), keeping its parent directory.
            "https://sourceforge.net/projects/android-x86/files/Release%209.0/" +
                "android-x86_64-9.0-r2.iso/next.iso",
            RomDownloader.resolveRedirect(base, "next.iso")
        )
        assertEquals(
            "https://example.invalid/images/cloud/bookworm/latest/debian-12-generic-arm64.qcow2",
            RomDownloader.resolveRedirect(
                "https://example.invalid/images/cloud/bookworm/latest/",
                "/images/cloud/bookworm/latest/debian-12-generic-arm64.qcow2"
            )
        )
    }

    @Test
    fun `resolveRedirect keeps the base url for blank locations`() {
        val base = "https://example.invalid/a/b.iso"
        assertEquals(base, RomDownloader.resolveRedirect(base, "   "))
    }

    // ------------------------------------------------------ Runtime download directory

    @Test
    fun `runtime downloader keeps downloads under the configured directory`() {
        val root = tempFolder.newFolder("novavm-runtime")
        val downloader = RomDownloader(runtimeDir = root)

        assertEquals(
            File(root, RomDownloader.DOWNLOAD_DIR_NAME).absolutePath,
            downloader.runtimeDownloadsDir.absolutePath
        )
        assertFalse("Constructor must not create the directory eagerly", downloader.runtimeDownloadsDir.exists())
        assertTrue(downloader.downloads.value.isEmpty())
    }

    @Test
    fun `default runtime directory is stable and non blank`() {
        val dir = RomDownloader.defaultRuntimeDir()
        assertNotNull(dir)
        assertTrue(dir.absolutePath.isNotBlank())
    }
}
