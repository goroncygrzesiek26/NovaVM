package com.novavm.app.engine

import android.content.Context
import android.net.Uri
import android.view.Surface
import app.aemu.core.Engine
import app.aemu.core.GuestImage
import app.aemu.core.GuestLog
import app.aemu.core.GuestVm
import app.aemu.core.ImageStore
import app.aemu.core.InputService
import app.aemu.core.Keeper
import app.aemu.core.VmPaths
import app.aemu.importer.Importer
import java.io.File

/** Lightweight, UI-friendly summary of an imported AEmulator guest image. */
data class AemuImageSummary(
    val id: String,
    val name: String,
    val release: String,
    val api: Int,
    val abi: String,
    val engine: String,
    val sizeBytes: Long,
    val createdAt: Long
)

/**
 * Rich NovaVM adapter over the embedded `:aemu:app` engine.
 * Keeps all `app.aemu.*` types behind a clean boundary so NovaVM ViewModels,
 * UI screens, and JVM unit tests stay decoupled from Android/AEMU internals.
 */
class AemuEngineAdapter(private val ctx: Context) {

    private var vm: GuestVm? = null
    private var activeVmId: String? = null
    private var activeImageId: String? = null

    init {
        Keeper.ensureChannel(ctx)
    }

    fun listImages(): List<AemuImageSummary> =
        ImageStore.list(ctx).map { it.toSummary() }

    fun findImage(id: String): AemuImageSummary? =
        ImageStore.get(ctx, id)?.toSummary()

    fun deleteImage(id: String): Boolean {
        if (activeImageId == id) stop()
        return runCatching {
            ImageStore.delete(ctx, id)
            true
        }.getOrDefault(false)
    }

    /**
     * Imports an Android ROM / rootfs archive (`.zip`, `.tar.gz`, `.img`, `.7z`, etc.)
     * into AEmulator's canonical `images/<id>/` directory.
     */
    fun importImage(
        uri: Uri,
        displayName: String,
        onProgress: (String, Float) -> Unit = { _, _ -> },
        onLog: (String) -> Unit = {}
    ): AemuImageSummary {
        val importer = Importer(ctx, onProgress, onLog)
        val raw = importer.import(uri, displayName)
        val imported = ensureProperEngine(raw)
        return imported.toSummary()
    }

    private fun ensureProperEngine(image: GuestImage): GuestImage {
        val isArm64 = image.abi.contains("arm64", ignoreCase = true) ||
            image.abi.contains("aarch64", ignoreCase = true)
        return if (isArm64 && image.engine == Engine.KK) {
            val fixed = image.copy(engine = Engine.N64)
            runCatching { ImageStore.save(ctx, fixed) }
            fixed
        } else {
            image
        }
    }

    /** Path to the guest software framebuffer (`dev/graphics/fb0`) for [imageId]. */
    fun framebufferFile(imageId: String): File = VmPaths(ctx, imageId).fb

    @Synchronized
    fun start(
        vmId: String,
        imageId: String,
        onLog: (String) -> Unit,
        onFrame: () -> Unit = {},
        onBootFinished: (running: Boolean, failure: String?) -> Unit = { _, _ -> }
    ): Boolean {
        if (vm != null) {
            if (activeVmId == vmId) return true
            stop()
        }
        val rawImage = ImageStore.get(ctx, imageId) ?: return false
        val image = ensureProperEngine(rawImage)
        val guest = GuestVm(ctx, image)
        guest.onLog(onLog)
        guest.onFrame = onFrame
        vm = guest
        activeVmId = vmId
        activeImageId = imageId
        Thread(
            {
                runCatching { guest.boot() }.onFailure { err ->
                    onLog("✖ boot exception: ${err.message ?: err.javaClass.simpleName}")
                }
                val running = isRunning(vmId)
                val fail = failureMessage(vmId)
                onBootFinished(running, fail)
            },
            "aemu-boot-$imageId"
        ).apply { isDaemon = true }.start()
        return true
    }

    @Synchronized
    fun stop(vmId: String? = null) {
        if (vmId != null && activeVmId != vmId) return
        runCatching { vm?.stop() }
        vm = null
        activeVmId = null
        activeImageId = null
    }

    @Synchronized
    fun isRunning(vmId: String? = null): Boolean {
        val guest = vm ?: return false
        if (vmId != null && activeVmId != vmId) return false
        return guest.state == GuestVm.State.PREPARING ||
            guest.state == GuestVm.State.BOOTING ||
            guest.state == GuestVm.State.RUNNING
    }

    @Synchronized
    fun isBootCompleted(vmId: String? = null): Boolean {
        val guest = vm ?: return false
        if (vmId != null && activeVmId != vmId) return false
        return guest.bootDoneAt > 0L
    }

    @Synchronized
    fun guestState(vmId: String? = null): String {
        val guest = vm ?: return "STOPPED"
        if (vmId != null && activeVmId != vmId) return "STOPPED"
        return guest.state.name
    }

    @Synchronized
    fun failureMessage(vmId: String? = null): String? {
        val guest = vm ?: return null
        if (vmId != null && activeVmId != vmId) return null
        return guest.failure?.toString()
    }

    @Synchronized
    fun attachSurface(surface: Surface?) {
        vm?.surface = surface
    }

    @Synchronized
    fun guestDisplaySize(): Pair<Int, Int>? {
        val s = vm?.img?.settings ?: return null
        return s.width.coerceAtLeast(1) to s.height.coerceAtLeast(1)
    }

    @Synchronized
    fun sendTouch(points: List<Triple<Int, Int, Int>>) {
        val guest = vm ?: return
        val mapped = points.map { (id, x, y) -> InputService.P(id, x, y) }
        guest.input.touch(mapped)
    }

    @Synchronized
    fun sendKey(linuxKeyCode: Int, down: Boolean) {
        vm?.input?.key(linuxKeyCode, down)
    }

    fun tailGuestLog(
        imageId: String,
        buffer: String = "main",
        bytes: Int = 64 * 1024
    ): List<String> {
        if (imageId.isBlank()) return emptyList()
        val root = VmPaths(ctx, imageId).root
        if (!root.isDirectory) return emptyList()
        return runCatching {
            GuestLog.tail(root, bytes, buffer).map { rec ->
                "${rec.prio}/${rec.tag}: ${rec.msg}"
            }
        }.getOrDefault(emptyList())
    }

    private fun GuestImage.toSummary(): AemuImageSummary = AemuImageSummary(
        id = id,
        name = name,
        release = release,
        api = api,
        abi = abi,
        engine = engine.name,
        sizeBytes = sizeBytes,
        createdAt = createdAt
    )
}
