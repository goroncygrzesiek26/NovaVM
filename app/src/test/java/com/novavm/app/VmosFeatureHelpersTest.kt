package com.novavm.app

import com.novavm.app.overlay.KeepAliveService
import com.novavm.app.overlay.VmScreenshotHelper
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests covering the testable portions of the screen-off keep-alive and
 * screenshot naming helpers.
 *
 * Only asserts pure logic independent of the Android runtime or filesystem:
 *  * [VmScreenshotHelper.buildScreenshotFileName] sanitization rules and timestamp formatting;
 *  * [KeepAliveService] companion constants and initial [KeepAliveService.isRunning] state.
 *
 * Timestamps are pinned to `1_700_000_000_000L` (= 2023-11-14T22:13:20Z) so expected
 * filenames are completely deterministic and independent of the host timezone.
 */
class VmosFeatureHelpersTest {

    private companion object {
        /** 2023-11-14T22:13:20Z */
        const val FIXED_TS = 1_700_000_000_000L
        const val FIXED_STAMP = "20231114_221320"

        /** 2025-01-01T00:00:00Z, used to verify different timestamps yield distinct filenames. */
        const val NEW_YEAR_TS = 1_735_689_600_000L
        const val NEW_YEAR_STAMP = "20250101_000000"
    }

    // --------------------------------------------------------- Filename sanitization

    @Test
    fun `spaces become single underscores`() {
        assertEquals(
            "NovaVM_Pixel_7_Pro_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("Pixel 7 Pro", FIXED_TS)
        )
        // Consecutive whitespace collapses into a single underscore, never leaving `Pixel__7`.
        assertEquals(
            "NovaVM_Pixel_7_Pro_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("Pixel   7\tPro", FIXED_TS)
        )
    }

    @Test
    fun `unicode characters are preserved verbatim`() {
        assertEquals(
            "NovaVM_\u6211\u7684\u865A\u62DF\u673A_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("\u6211\u7684\u865A\u62DF\u673A", FIXED_TS)
        )
        // Mixed Unicode + ASCII + ideographic space (U+3000) is also safe.
        assertEquals(
            "NovaVM_\u5DE5\u4F5C\u673A_Android_14_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("\u5DE5\u4F5C\u673A\u3000Android 14", FIXED_TS)
        )
    }

    @Test
    fun `path separators never leak into the file name`() {
        assertEquals(
            "NovaVM_a_b_c_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("a/b\\c", FIXED_TS)
        )
        // A name consisting only of separators collapses to empty and falls back to `vm`.
        assertEquals(
            "NovaVM_vm_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("///", FIXED_TS)
        )
    }

    @Test
    fun `windows reserved and control characters are replaced`() {
        assertEquals(
            "NovaVM_a_b_c_d_e_f_g_h_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("a<b>c:d\"e|f?g*h", FIXED_TS)
        )
        assertEquals(
            "NovaVM_vm_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("<>:\"|?*\u0000\u001F", FIXED_TS)
        )
    }

    @Test
    fun `blank and dot only names fall back to the default segment`() {
        assertEquals(
            "NovaVM_vm_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("", FIXED_TS)
        )
        assertEquals(
            "NovaVM_vm_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("   ", FIXED_TS)
        )
        assertEquals(
            "NovaVM_vm_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("...", FIXED_TS)
        )
        assertEquals(
            "NovaVM_vm_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("___", FIXED_TS)
        )
        assertEquals("vm", VmScreenshotHelper.sanitizeNameSegment(""))
    }

    @Test
    fun `leading and trailing separators are trimmed`() {
        assertEquals(
            "NovaVM_hidden_$FIXED_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("  ..hidden..  ", FIXED_TS)
        )
        assertEquals("hidden", VmScreenshotHelper.sanitizeNameSegment("__hidden__"))
        assertEquals("hidden", VmScreenshotHelper.sanitizeNameSegment("..hidden.."))
    }

    @Test
    fun `long names are clipped to the maximum slug length`() {
        val longName = "x".repeat(80)
        val fileName = VmScreenshotHelper.buildScreenshotFileName(longName, FIXED_TS)
        val slug = VmScreenshotHelper.sanitizeNameSegment(longName)

        assertEquals(VmScreenshotHelper.MAX_NAME_LENGTH, slug.length)
        assertEquals(
            "NovaVM_${"x".repeat(VmScreenshotHelper.MAX_NAME_LENGTH)}_$FIXED_STAMP.png",
            fileName
        )
        // After truncation, must not end with `_` or `.` so we never produce double underscores.
        assertFalse(slug.endsWith("_"))
        assertFalse(slug.endsWith("."))
    }

    @Test
    fun `file name keeps the required prefix extension and timestamp shape`() {
        val fileName = VmScreenshotHelper.buildScreenshotFileName("Pixel 7 Pro", FIXED_TS)
        assertTrue(fileName.startsWith("${VmScreenshotHelper.FILE_PREFIX}_"))
        assertTrue(fileName.endsWith(".png"))
        assertTrue(
            "Timestamp should match yyyyMMdd_HHmmss: $fileName",
            Regex("""^NovaVM_.+_\d{8}_\d{6}\.png$""").matches(fileName)
        )
        // Colons and slashes are forbidden on filesystems and must never appear.
        assertFalse(fileName.contains(":"))
        assertFalse(fileName.contains("/"))
        assertFalse(fileName.contains("\\"))
    }

    @Test
    fun `timestamps are rendered in fixed utc and are deterministic`() {
        assertEquals(
            "NovaVM_vm_$NEW_YEAR_STAMP.png",
            VmScreenshotHelper.buildScreenshotFileName("", NEW_YEAR_TS)
        )
        assertNotEquals(
            VmScreenshotHelper.buildScreenshotFileName("vm", FIXED_TS),
            VmScreenshotHelper.buildScreenshotFileName("vm", NEW_YEAR_TS)
        )
        // Repeated captures within the same millisecond yield the same name (callers add suffixes if needed).
        assertEquals(
            VmScreenshotHelper.buildScreenshotFileName("vm", FIXED_TS),
            VmScreenshotHelper.buildScreenshotFileName("vm", FIXED_TS)
        )
    }

    // --------------------------------------------- KeepAliveService initial state

    @Test
    fun `keep alive service starts in the not running state`() {
        assertTrue(KeepAliveService.isRunning is StateFlow<*>)
        assertFalse("isRunning must be false before the service is started", KeepAliveService.isRunning.value)
    }

    @Test
    fun `keep alive constants match the notification contract`() {
        assertEquals("novavm_keepalive", KeepAliveService.CHANNEL_ID)
        assertEquals("NovaVM:KeepAlive", KeepAliveService.WAKE_LOCK_TAG)
        assertEquals("NovaVM Keep-Alive Active", KeepAliveService.NOTIFICATION_TITLE)
        assertTrue(KeepAliveService.NOTIFICATION_TITLE.contains("Keep-Alive"))
        assertTrue(KeepAliveService.WAKE_LOCK_TIMEOUT_MS > 0L)
        assertEquals(
            "com.novavm.app.extra.RUNNING_VM_COUNT",
            KeepAliveService.EXTRA_RUNNING_COUNT
        )
    }
}
