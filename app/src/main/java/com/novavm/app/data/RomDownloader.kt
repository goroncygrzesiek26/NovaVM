package com.novavm.app.data

import com.novavm.app.engine.RuntimePackageItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/** Download task status. */
enum class DownloadStatus(val label: String) {
    IDLE("Idle"),
    DOWNLOADING("Downloading"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

/**
 * Progress snapshot for a single image download.
 *
 * [totalBytes] of `-1` means the server did not provide `Content-Length` (total
 * size unknown). In that case [progressFraction] returns 0, and the UI should
 * display the downloaded byte count rather than a percentage.
 */
data class RomDownloadState(
    val catalogId: String,
    val fileName: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val errorMessage: String? = null,
    val savedPath: String? = null
) {

    /** Completion fraction in 0f..1f; 0f when total size is unknown and not completed. */
    val progressFraction: Float
        get() {
            if (status == DownloadStatus.COMPLETED) return 1f
            if (totalBytes <= 0L) return 0f
            return (downloadedBytes.toDouble() / totalBytes.toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        }

    /** Percentage label such as `42%`. */
    val percentLabel: String
        get() = "${(progressFraction * 100f).toInt()}%"

    /** Size label such as `128.0 MB / 1.5 GB`, showing "Unknown" on the right if total is unknown. */
    val sizeLabel: String
        get() {
            val total = if (totalBytes > 0L) RomDownloader.formatBytes(totalBytes) else "Unknown"
            return "${RomDownloader.formatBytes(downloadedBytes)} / $total"
        }

    /** Speed label such as `3.2 MB/s`. */
    val speedLabel: String
        get() = RomDownloader.formatSpeed(speedBytesPerSec)

    /** True while the task is still active (downloading or paused and resumable). */
    val isActive: Boolean
        get() = status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED

    /** True when the task has reached a terminal state (completed, failed, or cancelled). */
    val isFinished: Boolean
        get() = status == DownloadStatus.COMPLETED ||
            status == DownloadStatus.FAILED ||
            status == DownloadStatus.CANCELLED
}

/**
 * General-purpose image downloader with resume support, manual redirect handling,
 * and throttled progress updates.
 *
 * Behavior:
 * - Writes to `<targetDir>/downloads/<id>.part` first and supports `Range: bytes=<n>-` resume.
 * - If the server ignores Range (returns 200 instead of 206), discards the partial file
 *   and restarts from byte 0 to avoid corrupt images.
 * - Manually follows 301/302/303/307/308 up to [MAX_REDIRECTS] hops, supporting
 *   cross-protocol (http -> https), cross-host, and relative `Location` headers.
 * - Validates `Content-Type` on 2xx responses: if `text/html` is returned (e.g. a
 *   directory listing or splash page), immediately fails the URL with [HTML_CONTENT_ERROR]
 *   so the downloader falls back to the next mirror.
 * - On primary URL failure, falls back in order to [RomCatalogItem.mirrorUrl] and
 *   [RomCatalogItem.extraMirrors] (Aliyun -> USTC -> Official -> TUNA, skipping blanks).
 * - Throttles progress updates by [progressIntervalMs] to avoid overloading Compose.
 * - Atomically moves completed ROMs into `romRepository.imagesDir` and calls
 *   [RomRepository.registerExistingImage] so no manual import is needed.
 * - [cancel] deletes the partial file; [pause] keeps it so [startDownload] can resume.
 *
 * Free of Android APIs so it can be verified directly in JVM unit tests.
 */
class RomDownloader(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val progressIntervalMs: Long = 250L,
    /** Root directory for runtime packages (QEMU binaries, UEFI firmware, etc.). */
    val runtimeDir: File = defaultRuntimeDir()
) {

    private val _downloads = MutableStateFlow<Map<String, RomDownloadState>>(emptyMap())

    /** All download task states keyed by catalogId (or runtime package id). */
    val downloads: StateFlow<Map<String, RomDownloadState>> = _downloads.asStateFlow()

    private val lock = Any()
    private val jobs = HashMap<String, Job>()
    private val tokens = HashMap<String, Long>()
    private var tokenSeed = 0L

    /** Download directory for runtime packages: `<runtimeDir>/downloads`. */
    val runtimeDownloadsDir: File
        get() = File(runtimeDir, DOWNLOAD_DIR_NAME)

    companion object {
        const val DOWNLOAD_DIR_NAME = "downloads"
        const val PART_SUFFIX = ".part"

        /** Maximum number of redirect hops to follow. */
        const val MAX_REDIRECTS = 6

        /** Standard error message when a server returns an HTML page instead of a binary file. */
        const val HTML_CONTENT_ERROR = "URL returned an HTML page instead of a binary image"

        private const val BUFFER_SIZE = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 30_000

        /**
         * User-Agent masquerading as curl.
         *
         * SourceForge `/download` endpoints return an HTML countdown page to browser UAs
         * and only emit an immediate 302 direct link for CLI UAs; USTC, Aliyun, and
         * university mirrors also frequently return 403 for unfamiliar custom UAs.
         * Using a standard curl UA retrieves the binary payload reliably on both.
         */
        private const val USER_AGENT = "curl/8.7.1"

        private val UNITS = arrayOf("KB", "MB", "GB", "TB", "PB")

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        /** Default root directory for runtime packages (temp/cache directory on Android). */
        fun defaultRuntimeDir(): File =
            File(System.getProperty("java.io.tmpdir") ?: ".", "novavm-runtime")

        /** Human-readable byte size, e.g. `0 B`, `512 B`, `1.5 KB`, `2.0 GB`. */
        fun formatBytes(bytes: Long): String {
            if (bytes < 0L) return "Unknown"
            if (bytes < 1024L) return "$bytes B"
            var value = bytes.toDouble() / 1024.0
            var index = 0
            while (value >= 1024.0 && index < UNITS.lastIndex) {
                value /= 1024.0
                index++
            }
            val text = if (value >= 100.0) {
                String.format(Locale.ROOT, "%.0f", value)
            } else {
                String.format(Locale.ROOT, "%.1f", value)
            }
            return "$text ${UNITS[index]}"
        }

        /** Human-readable transfer speed, e.g. `0 B/s`, `1.0 KB/s`, `3.0 MB/s`. */
        fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec < 0L) return "Unknown"
            if (bytesPerSec == 0L) return "0 B/s"
            return formatBytes(bytesPerSec) + "/s"
        }

        /**
         * Returns true if [code] is a redirect status that should be followed manually.
         *
         * 303 requires switching to GET; since downloads only use GET, it is handled identically.
         */
        fun isRedirectStatus(code: Int): Boolean = code in REDIRECT_CODES

        /**
         * Returns true if `Content-Type` indicates an HTML page (e.g. a directory listing
         * or login/interstitial page). Case-insensitive and ignores parameters like `; charset=...`.
         */
        fun isHtmlContentType(contentType: String?): Boolean {
            val value = contentType?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (value.isEmpty()) return false
            return value.contains("text/html") || value.contains("application/xhtml")
        }

        /**
         * Resolves a `Location` header to an absolute URL:
         * - `http(s)://...` is used as-is (cross-protocol / cross-host);
         * - `//host/path` inherits the scheme of [baseUrl];
         * - anything else is resolved relative to [baseUrl].
         */
        fun resolveRedirect(baseUrl: String, location: String): String {
            val target = location.trim()
            if (target.isEmpty()) return baseUrl
            val lower = target.lowercase(Locale.ROOT)
            if (lower.startsWith("http://") || lower.startsWith("https://")) return target
            return try {
                URI(baseUrl).resolve(target).toString()
            } catch (error: Exception) {
                baseUrl
            }
        }
    }

    // ---------------------------------------------------------------- Queries

    /** Returns the download state for a given catalog/item id. */
    fun stateOf(catalogId: String): RomDownloadState? = _downloads.value[catalogId]

    // ---------------------------------------------------------------- Controls

    /**
     * Starts (or resumes) downloading catalog item [item].
     *
     * Already downloading tasks are ignored; paused, failed, or cancelled tasks
     * resume from any partial file on disk. Automatically registers into [romRepository]
     * upon completion.
     */
    fun startDownload(item: RomCatalogItem, romRepository: RomRepository) {
        if (stateOf(item.id)?.status == DownloadStatus.DOWNLOADING) return

        val fileName = resolveFileName(item)
        val partFile = File(downloadsDir(romRepository), "${item.id}$PART_SUFFIX")
        val token = beginTask(item.id, fileName, partFile)

        val job = scope.launch {
            runTransfer(
                catalogId = item.id,
                fileName = fileName,
                partFile = partFile,
                candidates = candidateUrls(item.downloadUrl, item.mirrorUrl, item.extraMirrors),
                token = token,
                commit = { part ->
                    val target = commitFile(part, romRepository, fileName)
                    var warning: String? = null
                    runCatching {
                        romRepository.registerExistingImage(
                            file = target,
                            displayName = "${item.name} ${item.version}",
                            architecture = item.architecture
                        )
                    }.onFailure { error ->
                        warning = "Image downloaded, but failed to register in ROM library: " +
                            (error.message ?: error.javaClass.simpleName)
                    }
                    CommitOutcome(file = target, warning = warning)
                }
            )
        }
        synchronized(lock) { jobs[item.id] = job }
    }

    /**
     * Downloads a runtime package (QEMU executable, UEFI firmware, etc.) into [runtimeDownloadsDir].
     *
     * Shares the same [downloads] state flow, `.part` resume, redirect following, and HTML
     * detection as catalog ROMs, so the UI can reuse the same progress components.
     * [onCompletedFile] is invoked once the file is saved.
     */
    fun startRuntimeDownload(
        itemId: String,
        fileName: String,
        url: String,
        mirrorUrl: String = "",
        onCompletedFile: (File) -> Unit = {}
    ) {
        startRuntimeTransfer(
            itemId = itemId,
            fileName = fileName,
            url = url,
            mirrorUrl = mirrorUrl,
            targetDir = runtimeDownloadsDir,
            onCompletedFile = onCompletedFile
        )
    }

    /**
     * Downloads a runtime catalog item ([RuntimePackageItem]).
     *
     * Shares the same [downloads] state flow and transfer pipeline as catalog ROMs:
     * `.part` resume, manual 301/302/303/307/308 redirect following (up to [MAX_REDIRECTS] hops),
     * HTML page rejection, and automatic fallback to [RuntimePackageItem.mirrorUrl] when the
     * primary URL fails with [HTML_CONTENT_ERROR].
     * Saves to `<runtimeDir>/downloads/<targetFileName>` and invokes [onCompletedFile] when ready.
     *
     * @param item Runtime catalog item (QEMU binary, UEFI firmware, or bundle).
     * @param runtimeDir Root download directory for runtime components (creates `downloads/` inside).
     * @param onCompletedFile Completion callback receiving the final downloaded file.
     */
    fun startRuntimeDownload(
        item: RuntimePackageItem,
        runtimeDir: File,
        onCompletedFile: (File) -> Unit
    ) {
        startRuntimeTransfer(
            itemId = item.id,
            fileName = item.targetFileName,
            url = item.downloadUrl,
            mirrorUrl = item.mirrorUrl,
            targetDir = File(runtimeDir, DOWNLOAD_DIR_NAME),
            onCompletedFile = onCompletedFile
        )
    }

    /** Shared implementation for [startRuntimeDownload] writing into [targetDir]. */
    private fun startRuntimeTransfer(
        itemId: String,
        fileName: String,
        url: String,
        mirrorUrl: String,
        targetDir: File,
        onCompletedFile: (File) -> Unit
    ) {
        require(itemId.isNotBlank()) { "itemId must not be blank" }
        if (stateOf(itemId)?.status == DownloadStatus.DOWNLOADING) return

        val declared = sanitizeFileName(fileName)
        val targetName = if (declared.isBlank()) itemId else declared
        val dir = targetDir
        val partFile = File(dir, "$itemId$PART_SUFFIX")
        val token = beginTask(itemId, targetName, partFile)

        val job = scope.launch {
            runTransfer(
                catalogId = itemId,
                fileName = targetName,
                partFile = partFile,
                candidates = candidateUrls(url, mirrorUrl),
                token = token,
                commit = { part ->
                    ensureDir(dir)
                    val target = uniqueTarget(dir, targetName)
                    moveInto(part, target)
                    // Crucial: never swallow exceptions with runCatching here. If
                    // RuntimeSetupManager.importBinary / importRuntimeArchive fails during
                    // installation, the exception must propagate to runTransfer's catch block
                    // so the state transitions to DownloadStatus.FAILED with the real reason
                    // instead of falsely showing "Completed" for an unusable runtime.
                    try {
                        onCompletedFile(target)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        throw IOException(
                            "File downloaded, but installation failed: " +
                                (error.message ?: error.javaClass.simpleName),
                            error
                        )
                    }
                    CommitOutcome(file = target, warning = null)
                }
            )
        }
        synchronized(lock) { jobs[itemId] = job }
    }

    /** Pauses the download while keeping the partial file so [startDownload] can resume. */
    fun pause(catalogId: String) {
        val current = stateOf(catalogId) ?: return
        if (current.status != DownloadStatus.DOWNLOADING) return
        publish(current.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
        cancelJob(catalogId)
    }

    /** Cancels the download and discards the partial file. */
    fun cancel(catalogId: String) {
        val current = stateOf(catalogId) ?: return
        if (current.isFinished) return
        publish(current.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L))
        cancelJob(catalogId)
    }

    /** Cancels all in-progress download tasks. */
    fun cancelAll() {
        val ids = synchronized(lock) { jobs.keys.toList() }
        ids.forEach(::cancel)
    }

    /** Removes a record from the state map without deleting any saved image file. */
    fun forget(catalogId: String) {
        _downloads.update { it - catalogId }
    }

    // ---------------------------------------------------------------- Internals

    private fun publish(state: RomDownloadState) {
        _downloads.update { it + (state.catalogId to state) }
    }

    /** Publishes only if [token] still matches the active task, preventing stale overwrites. */
    private fun publishIfCurrent(catalogId: String, token: Long, state: RomDownloadState) {
        if (!isCurrent(catalogId, token)) return
        publish(state)
    }

    private fun isCurrent(catalogId: String, token: Long): Boolean =
        synchronized(lock) { tokens[catalogId] == token }

    private fun cancelJob(catalogId: String) {
        synchronized(lock) { jobs.remove(catalogId) }?.cancel()
    }

    /** Resets the task slot, publishes the initial state, and returns the task token. */
    private fun beginTask(catalogId: String, fileName: String, partFile: File): Long {
        val alreadyOnDisk = if (partFile.isFile) partFile.length() else 0L
        val knownTotal = stateOf(catalogId)?.totalBytes?.takeIf { it > 0L } ?: -1L

        val token = synchronized(lock) {
            jobs.remove(catalogId)?.cancel()
            val next = ++tokenSeed
            tokens[catalogId] = next
            next
        }

        publish(
            RomDownloadState(
                catalogId = catalogId,
                fileName = fileName,
                downloadedBytes = alreadyOnDisk,
                totalBytes = knownTotal,
                speedBytesPerSec = 0L,
                status = DownloadStatus.DOWNLOADING
            )
        )
        return token
    }

    /** Primary URL + mirror + extra mirrors (deduplicated, non-blank, preserving order). */
    private fun candidateUrls(
        primary: String,
        mirror: String,
        extraMirrors: List<String> = emptyList()
    ): List<String> = (listOf(primary, mirror) + extraMirrors)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    /** Result of committing a completed download. */
    private data class CommitOutcome(val file: File, val warning: String?)

    /** Mutable counters for a single transfer attempt, used to report progress on failure. */
    private class TransferCounters {
        var downloaded = 0L
        var totalBytes = -1L

        /** Bytes actually written to disk in this attempt, used to judge whether the partial file is trustworthy. */
        var written = 0L
    }

    /**
     * Tries each URL in [candidates] in order and hands the first successful download to [commit].
     *
     * If a candidate fails (HTTP error, HTML page, dropped connection), the downloader falls back
     * to the next URL; the last error is reported only if every candidate fails.
     */
    private suspend fun runTransfer(
        catalogId: String,
        fileName: String,
        partFile: File,
        candidates: List<String>,
        token: Long,
        commit: (File) -> CommitOutcome
    ) = withContext(Dispatchers.IO) {
        val counters = TransferCounters()
        try {
            ensureDir(partFile.parentFile)

            var lastError: Exception? = null
            var succeeded = false
            for (url in candidates) {
                counters.written = 0L
                counters.downloaded = if (partFile.isFile) partFile.length() else 0L
                counters.totalBytes = stateOf(catalogId)?.totalBytes?.takeIf { it > 0L } ?: -1L
                try {
                    transferFrom(url, catalogId, fileName, partFile, token, counters)
                    succeeded = true
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // Discard partial data if this attempt wrote untrusted bytes (HTML page
                    // or truncated payload) so the next mirror does not stitch a corrupt image.
                    if (counters.written > 0L) {
                        partFile.delete()
                        counters.downloaded = 0L
                    }
                    lastError = error
                }
            }
            if (!succeeded) {
                throw lastError
                    ?: IOException("No available download URLs (tried ${candidates.size})")
            }

            val outcome = commit(partFile)
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = outcome.file.name,
                    downloadedBytes = counters.downloaded,
                    totalBytes = maxOf(counters.totalBytes, counters.downloaded),
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.COMPLETED,
                    errorMessage = outcome.warning,
                    savedPath = outcome.file.absolutePath
                )
            )
        } catch (cancelled: CancellationException) {
            val existing = stateOf(catalogId)
            val finalStatus = when (existing?.status) {
                DownloadStatus.PAUSED -> DownloadStatus.PAUSED
                else -> DownloadStatus.CANCELLED
            }
            val bytesKept = bytesOnDisk(partFile, counters.downloaded)
            if (finalStatus == DownloadStatus.CANCELLED) partFile.delete()
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = fileName,
                    downloadedBytes = bytesKept,
                    totalBytes = counters.totalBytes,
                    speedBytesPerSec = 0L,
                    status = finalStatus,
                    errorMessage = null,
                    savedPath = null
                )
            )
            throw cancelled
        } catch (error: Exception) {
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = fileName,
                    downloadedBytes = bytesOnDisk(partFile, counters.downloaded),
                    totalBytes = counters.totalBytes,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.FAILED,
                    errorMessage = error.message?.takeIf { it.isNotBlank() }
                        ?: "Download failed: ${error.javaClass.simpleName}",
                    savedPath = null
                )
            )
        } finally {
            synchronized(lock) {
                // Only clear our own job slot so a restarted task's reference is preserved.
                if (tokens[catalogId] == token) jobs.remove(catalogId)
            }
        }
    }

    /** Streams bytes from [url] into [partFile] with resume, redirects, and HTML validation. */
    private suspend fun transferFrom(
        url: String,
        catalogId: String,
        fileName: String,
        partFile: File,
        token: Long,
        counters: TransferCounters
    ) {
        val (connection, offset) = openForDownload(url, partFile)
        try {
            val contentLength = connection.contentLengthLong
            counters.totalBytes = if (contentLength > 0L) contentLength + offset else -1L
            counters.downloaded = offset
            publishIfCurrent(
                catalogId,
                token,
                RomDownloadState(
                    catalogId = catalogId,
                    fileName = fileName,
                    downloadedBytes = counters.downloaded,
                    totalBytes = counters.totalBytes,
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.DOWNLOADING
                )
            )

            var lastSampleBytes = counters.downloaded
            var lastSampleAt = clock()
            var lastPublishAt = lastSampleAt
            val buffer = ByteArray(BUFFER_SIZE)

            connection.inputStream.use { input ->
                FileOutputStream(partFile, offset > 0L).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        counters.downloaded += read
                        counters.written += read

                        val now = clock()
                        if (now - lastPublishAt >= progressIntervalMs) {
                            val elapsed = (now - lastSampleAt).coerceAtLeast(1L)
                            val speed = (counters.downloaded - lastSampleBytes) * 1000L / elapsed
                            lastSampleBytes = counters.downloaded
                            lastSampleAt = now
                            lastPublishAt = now
                            publishIfCurrent(
                                catalogId,
                                token,
                                RomDownloadState(
                                    catalogId = catalogId,
                                    fileName = fileName,
                                    downloadedBytes = counters.downloaded,
                                    totalBytes = counters.totalBytes,
                                    speedBytesPerSec = speed,
                                    status = DownloadStatus.DOWNLOADING
                                )
                            )
                        }
                    }
                }
            }

            if (counters.totalBytes > 0L && counters.downloaded < counters.totalBytes) {
                throw IOException(
                    formatError(
                        "Connection interrupted early: ${formatBytes(counters.downloaded)} / " +
                            formatBytes(counters.totalBytes),
                        url
                    )
                )
            }
            if (counters.downloaded <= 0L) {
                throw IOException(formatError("Server returned empty content, cannot be used as an image", url))
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Extracts the hostname from a URL, falling back to the raw string if unparseable. */
    private fun hostOf(url: String): String =
        try {
            URI(url).host?.takeIf { it.isNotBlank() } ?: url
        } catch (error: Exception) {
            url
        }

    /**
     * Unified error format: `HTTP <code> · <host> · <reason>`, omitting any blank parts.
     *
     * Gives the user a concise single line indicating whether the failure is an unreachable
     * host, HTTP 403, an HTML page response, or an interrupted stream.
     */
    private fun formatError(reason: String, url: String, statusCode: Int? = null): String =
        listOfNotNull(
            statusCode?.let { "HTTP $it" },
            hostOf(url).takeIf { it.isNotBlank() },
            reason.takeIf { it.isNotBlank() }
        ).joinToString(" · ")

    /**
     * Opens [url] and advances to the final 2xx response, following redirects and checking
     * status code and `Content-Type`. If the server ignores `Range`, deletes the partial file
     * and restarts from byte 0. Returns the connection and effective start offset.
     */
    private fun openForDownload(url: String, partFile: File): Pair<HttpURLConnection, Long> {
        var offset = if (partFile.isFile) partFile.length() else 0L
        var connection = openConnectionFollowingRedirects(url, offset)
        var code = connection.responseCode
        if (offset > 0L && code != HttpURLConnection.HTTP_PARTIAL) {
            // Server ignored Range; discard partial file and restart from scratch.
            connection.disconnect()
            partFile.delete()
            offset = 0L
            connection = openConnectionFollowingRedirects(url, 0L)
            code = connection.responseCode
        }
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException(formatError("Server rejected the request", url, code))
        }
        if (isHtmlContentType(connection.contentType)) {
            connection.disconnect()
            throw IOException(formatError(HTML_CONTENT_ERROR, url))
        }
        return connection to offset
    }

    /**
     * Opens a connection and manually follows up to [MAX_REDIRECTS] redirects.
     *
     * Manual handling (`instanceFollowRedirects = false`) supports cross-protocol
     * (http -> https) and cross-host redirects while preserving the `Range` header.
     */
    private fun openConnectionFollowingRedirects(
        urlString: String,
        resumeFrom: Long
    ): HttpURLConnection {
        var current = urlString
        var hops = 0
        while (true) {
            val connection = openConnection(current, resumeFrom)
            val code = try {
                connection.responseCode
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }
            if (!isRedirectStatus(code)) return connection

            val location = try {
                connection.getHeaderField("Location")
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }
            connection.disconnect()
            if (location.isNullOrBlank()) {
                throw IOException(formatError("Server did not return a redirect target (Location)", current, code))
            }
            if (hops >= MAX_REDIRECTS) {
                throw IOException(formatError("Exceeded $MAX_REDIRECTS redirects; aborting URL", current))
            }
            current = resolveRedirect(current, location)
            hops++
        }
    }

    private fun openConnection(urlString: String, resumeFrom: Long): HttpURLConnection {
        val connection = URL(urlString).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        // Redirects are handled manually in openConnectionFollowingRedirects.
        connection.instanceFollowRedirects = false
        connection.requestMethod = "GET"
        // Masquerade as curl and accept any content type so SourceForge returns a 302
        // direct link (instead of an HTML countdown page) and mirrors do not reject an
        // unfamiliar UA with 403. Every request (including redirect hops) passes through here.
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", "*/*")
        if (resumeFrom > 0L) {
            connection.setRequestProperty("Range", "bytes=$resumeFrom-")
        }
        return connection
    }

    /** Download directory: `<romRepository.rootDir>/downloads`. */
    private fun downloadsDir(romRepository: RomRepository): File =
        File(romRepository.rootDir, DOWNLOAD_DIR_NAME)

    /**
     * Final filename under `roms/images/`: prefers [RomCatalogItem.fileName], falls back
     * to the last URL path segment, then `<name>-<version>.img`, sanitized for safety.
     */
    private fun resolveFileName(item: RomCatalogItem): String {
        val fromUrl = item.downloadUrl
            .substringAfterLast('/')
            .substringBefore('?')
            .substringBefore('#')
        // Prefer the catalog's declared fileName; infer from URL only if blank.
        val candidate = item.fileName
            .ifBlank { fromUrl }
            .takeIf { it.contains('.') && !it.startsWith("index") }
            ?: "${item.name}-${item.version}.img"
        val cleaned = sanitizeFileName(candidate)
        return if (cleaned.isBlank()) "${item.id}.img" else cleaned
    }

    /** Keeps only safe filename characters and strips any path traversal segments. */
    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        return base
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_', '.')
            .take(120)
    }

    private fun commitFile(partFile: File, romRepository: RomRepository, fileName: String): File {
        val imagesDir = romRepository.imagesDir
        ensureDir(imagesDir)
        val target = uniqueTarget(imagesDir, fileName)
        moveInto(partFile, target)
        return target
    }

    private fun moveInto(partFile: File, target: File) {
        if (partFile.renameTo(target)) return
        partFile.copyTo(target, overwrite = true)
        partFile.delete()
    }

    private fun uniqueTarget(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem-$counter$ext")
            counter++
        }
        return candidate
    }

    private fun bytesOnDisk(partFile: File, downloaded: Long): Long =
        if (partFile.isFile) maxOf(downloaded, partFile.length()) else downloaded

    private fun ensureDir(dir: File?) {
        if (dir == null || dir.isDirectory) return
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Unable to create directory: ${dir.absolutePath}")
        }
    }
}
