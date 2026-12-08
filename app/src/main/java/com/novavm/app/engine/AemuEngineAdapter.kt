package com.novavm.app.engine

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import app.aemu.core.Engine
import app.aemu.core.GuestImage
import app.aemu.core.GuestLog
import app.aemu.core.GuestVm
import app.aemu.core.ImageStore
import app.aemu.core.InputService
import app.aemu.core.Keeper
import app.aemu.core.RootMethod
import app.aemu.core.VmPaths
import app.aemu.importer.Importer
import java.io.File

/** Real, persisted AEmulator `VmSettings` editable from NovaVM's UI. */
data class AemuVmSettings(
    val width: Int = 540,
    val height: Int = 960,
    val density: Int = 240,
    val fbHz: Int = 60,
    val ramMb: Int = 0,
    val hostResolution: Boolean = false,
    val scale1x: Boolean = false,
    val gpu: Boolean = true,
    val vulkan: Boolean = false,
    val hwui: Boolean = true,
    val jit: Boolean = true,
    val lowRam: Boolean = false,
    val radio: Boolean = true,
    val dualSim: Boolean = false,
    val wifi: Boolean = false,
    val wifiSsid: String = "AEmulator-WiFi",
    val wifiAutoConnect: Boolean = true,
    val vpn: Boolean = true,
    val netProxy: Boolean = true,
    val adbNet: Boolean = false,
    val rootMethod: String = "none",
    val skipSetupWizard: Boolean = false,
    val disableGoogleApps: Boolean = false,
    val disableWatchdog: Boolean = false,
    val useArtBootImage: Boolean = false,
    val spoofTreble: Boolean = false,
    val spoofSar: Boolean = false,
    val folderShare: Boolean = false,
    val sdSource: String = "",
    val sdSizeMb: Int = 8000,
    val gps: Boolean = false,
    val nfc: Boolean = false,
    val fingerprint: Boolean = true,
    val camera: Boolean = false,
    val microphone: Boolean = false,
    val bluetooth: Boolean = false,
    val bluetoothEmulated: Boolean = false,
    val motionSensors: Boolean = false,
    val vibration: Boolean = true,
    val hostBattery: Boolean = true,
    val imei: String = "",
    val serial: String = ""
) {
    val isRootEnabled: Boolean get() = rootMethod != "none" && rootMethod.isNotBlank()
}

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

/** Local firmware file discovered in shared storage for zero-copy direct import. */
data class LocalFirmwareCandidate(
    val path: String,
    val name: String,
    val folder: String,
    val sizeBytes: Long,
    val lastModified: Long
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
    @Volatile
    private var activeImporter: Importer? = null

    init {
        Keeper.ensureChannel(ctx)
    }

    fun listImages(): List<AemuImageSummary> =
        ImageStore.list(ctx).map { it.toSummary() }

    fun listAllSettings(): Map<String, AemuVmSettings> =
        ImageStore.list(ctx).associate { it.id to it.settings.toAemuVmSettings() }

    fun findImage(id: String): AemuImageSummary? =
        ImageStore.get(ctx, id)?.toSummary()

    /**
     * Returns the phone's full physical portrait screen size (rounded down to even numbers,
     * matching AEmulator's DisplayGeometry.hostGuestSize) and native densityDpi.
     */
    @Suppress("DEPRECATION")
    fun hostDisplayMetrics(): Triple<Int, Int, Int> {
        val dm = ctx.resources.displayMetrics
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val (rawW, rawH) = if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else if (wm != null) {
            val real = DisplayMetrics()
            runCatching { wm.defaultDisplay?.getRealMetrics(real) }
            if (real.widthPixels >= 320 && real.heightPixels >= 320) {
                real.widthPixels to real.heightPixels
            } else {
                dm.widthPixels to dm.heightPixels
            }
        } else {
            dm.widthPixels to dm.heightPixels
        }
        val portraitW = minOf(rawW, rawH).coerceAtLeast(320) and -2
        val portraitH = maxOf(rawW, rawH).coerceAtLeast(320) and -2
        val dpi = dm.densityDpi.coerceIn(120, 640)
        return Triple(portraitW, portraitH, dpi)
    }

    fun loadSettings(imageId: String): AemuVmSettings? {
        val s = ImageStore.get(ctx, imageId)?.settings ?: return null
        return s.toAemuVmSettings()
    }

    private fun app.aemu.core.VmSettings.toAemuVmSettings(): AemuVmSettings = AemuVmSettings(
        width = width,
        height = height,
        density = density,
        fbHz = fbHz,
        ramMb = ramMb,
        hostResolution = hostResolution,
        scale1x = scale1x,
        gpu = gpu,
        vulkan = vulkan,
        hwui = hwui,
        jit = jit,
        lowRam = lowRam,
        radio = radio,
        dualSim = dualSim,
        wifi = wifi,
        wifiSsid = wifiSsid,
        wifiAutoConnect = wifiAutoConnect,
        vpn = vpn,
        netProxy = netProxy,
        adbNet = adbNet,
        rootMethod = rootMethod.id,
        skipSetupWizard = skipSetupWizard,
        disableGoogleApps = disableGoogleApps,
        disableWatchdog = disableWatchdog,
        useArtBootImage = useArtBootImage,
        spoofTreble = spoofTreble,
        spoofSar = spoofSar,
        folderShare = folderShare,
        sdSource = sdSource,
        sdSizeMb = sdSizeMb,
        gps = gps,
        nfc = nfc,
        fingerprint = fingerprint,
        camera = camera,
        microphone = microphone,
        bluetooth = bluetooth,
        bluetoothEmulated = bluetoothEmulated,
        motionSensors = motionSensors,
        vibration = vibration,
        hostBattery = hostBattery,
        imei = imei,
        serial = serial
    )

    fun saveSettings(imageId: String, updated: AemuVmSettings): AemuVmSettings? {
        val image = ImageStore.get(ctx, imageId) ?: return null
        val (hostW, hostH, hostDpi) = hostDisplayMetrics()
        val targetW = if (updated.hostResolution) hostW else updated.width
        val targetH = if (updated.hostResolution) hostH else updated.height
        val targetDpi = if (updated.hostResolution) hostDpi else updated.density
        val merged = image.settings.copy(
            width = targetW.coerceIn(320, 4096),
            height = targetH.coerceIn(320, 4096),
            density = targetDpi.coerceIn(120, 640),
            fbHz = updated.fbHz.coerceIn(15, 144),
            ramMb = updated.ramMb.coerceIn(0, 32768),
            hostResolution = updated.hostResolution,
            scale1x = updated.scale1x,
            gpu = updated.gpu,
            vulkan = updated.vulkan,
            hwui = updated.hwui,
            jit = updated.jit,
            lowRam = updated.lowRam,
            radio = updated.radio,
            dualSim = updated.dualSim,
            wifi = updated.wifi,
            wifiSsid = updated.wifiSsid.trim().ifBlank { "AEmulator-WiFi" },
            wifiAutoConnect = updated.wifiAutoConnect,
            vpn = updated.vpn,
            netProxy = updated.netProxy,
            adbNet = updated.adbNet,
            rootMethod = RootMethod.fromId(updated.rootMethod),
            skipSetupWizard = updated.skipSetupWizard,
            disableGoogleApps = updated.disableGoogleApps,
            disableWatchdog = updated.disableWatchdog,
            useArtBootImage = updated.useArtBootImage,
            spoofTreble = updated.spoofTreble,
            spoofSar = updated.spoofSar,
            folderShare = updated.folderShare,
            sdSource = updated.sdSource,
            sdSizeMb = updated.sdSizeMb.coerceIn(512, 512_000),
            gps = updated.gps,
            nfc = updated.nfc,
            fingerprint = updated.fingerprint,
            camera = updated.camera,
            microphone = updated.microphone,
            bluetooth = updated.bluetooth,
            bluetoothEmulated = updated.bluetoothEmulated,
            motionSensors = updated.motionSensors,
            vibration = updated.vibration,
            hostBattery = updated.hostBattery,
            imei = updated.imei.trim(),
            serial = updated.serial.trim()
        )
        return runCatching {
            ImageStore.save(ctx, image.copy(settings = merged))
            merged.toAemuVmSettings()
        }.getOrNull()
    }

    fun deleteImage(id: String): Boolean {
        if (activeImageId == id) stop()
        return runCatching {
            val dir = VmPaths(ctx, id).dir
            // Remove image.json first so the image disappears immediately from ImageStore.list()
            // even while a multi-GB rootfs is being wiped.
            File(dir, "image.json").delete()
            // Ensure directories are rwx before wiping (Android 14-17 rootfs often has 0555/0500 dirs).
            runCatching {
                Runtime.getRuntime().exec(arrayOf("sh", "-c", "chmod -R u+rwx \"$1\" 2>/dev/null; rm -rf \"$1\"", "--", dir.absolutePath)).waitFor()
            }
            if (dir.exists()) {
                ImageStore.delete(ctx, id)
            }
            !dir.exists() || !File(dir, "image.json").exists()
        }.getOrDefault(false)
    }

    /**
     * Imports one or more Android ROM / rootfs files (`.zip`, `.tar.gz`, `.img`, `.7z`, `.aessvm`, etc.)
     * into AEmulator's canonical `images/<id>/` directory.
     * Passing `file://` URIs enables direct zero-copy seekable reads without SAF copying.
     */
    fun importImages(
        sources: List<Pair<Uri, String>>,
        onProgress: (String, Float) -> Unit = { _, _ -> },
        onLog: (String) -> Unit = {}
    ): AemuImageSummary {
        val importer = Importer(ctx, onProgress, onLog)
        activeImporter = importer
        return try {
            val mapped = sources.map { (uri, name) -> Importer.Source(uri, name) }
            val raw = importer.importAll(mapped)
            val imported = ensureProperEngine(raw)
            imported.toSummary()
        } finally {
            if (activeImporter === importer) activeImporter = null
        }
    }

    fun importImage(
        uri: Uri,
        displayName: String,
        onProgress: (String, Float) -> Unit = { _, _ -> },
        onLog: (String) -> Unit = {}
    ): AemuImageSummary = importImages(listOf(uri to displayName), onProgress, onLog)

    /** Requests cooperative cancellation of any in-flight firmware import. */
    fun cancelImport() {
        activeImporter?.cancelled = true
    }

    /**
     * Factory-resets an AEMU image by wiping only its `/data` directory while keeping
     * `/system`, `/vendor`, `/product`, `boot.img`, and `image.json` intact.
     */
    fun factoryResetImage(imageId: String): Boolean {
        if (activeImageId == imageId) stop()
        return runCatching {
            val dataDir = File(VmPaths(ctx, imageId).root, "data")
            if (dataDir.isDirectory) {
                runCatching {
                    Runtime.getRuntime().exec(
                        arrayOf("sh", "-c", "chmod -R u+rwx \"$1\" 2>/dev/null; rm -rf \"$1\"/* \"$1\"/.[!.]* 2>/dev/null", "--", dataDir.absolutePath)
                    ).waitFor()
                }
            }
            dataDir.mkdirs()
            true
        }.getOrDefault(false)
    }

    /** Clones an existing AEMU image with a clean `/data` (factory-reset copy) without re-unpacking archives. */
    fun cloneImage(
        imageId: String,
        newName: String? = null,
        onProgress: (String) -> Unit = {}
    ): AemuImageSummary? {
        val src = ImageStore.get(ctx, imageId) ?: return null
        val targetName = newName?.takeIf { it.isNotBlank() } ?: "${src.name} (Clone)"
        val cloned = ImageStore.clone(
            ctx = ctx,
            src = src,
            name = targetName,
            copyData = false,
            progress = onProgress
        )
        return ensureProperEngine(cloned).toSummary()
    }

    /**
     * Scans common shared-storage directories for firmware archives/images so the user can
     * import them via direct `file://` URIs (zero SAF copy overhead).
     */
    fun scanLocalFirmwareFiles(): List<LocalFirmwareCandidate> {
        val roots = listOf(
            File("/storage/emulated/0/Download"),
            File("/storage/emulated/0/Documents"),
            File("/storage/emulated/0/AEmulatorPlus"),
            File("/storage/emulated/0")
        )
        val extensions = setOf(
            "zip", "7z", "rar", "tar", "tgz", "gz", "xz", "bz2",
            "img", "iso", "bin", "ftf", "sin", "kdz", "aessvm", "md5", "wim", "cab"
        )
        val seen = LinkedHashSet<String>()
        val results = ArrayList<LocalFirmwareCandidate>()

        fun consider(file: File, maxDepth: Int) {
            if (!file.canRead()) return
            if (file.isDirectory) {
                if (maxDepth <= 0) return
                val name = file.name
                if (name.startsWith(".") || name == "Android") return
                file.listFiles()?.forEach { child -> consider(child, maxDepth - 1) }
                return
            }
            if (!file.isFile || file.length() < 1024L * 1024L) return
            val ext = file.name.substringAfterLast('.', "").lowercase()
            if (ext !in extensions) return
            val abs = file.absolutePath
            if (!seen.add(abs)) return
            results += LocalFirmwareCandidate(
                path = abs,
                name = file.name,
                folder = file.parentFile?.name.orEmpty(),
                sizeBytes = file.length(),
                lastModified = file.lastModified()
            )
        }

        roots.forEachIndexed { idx, dir ->
            if (dir.isDirectory && dir.canRead()) {
                // Depth 2 for Download/Documents/AEmulatorPlus, depth 1 for top-level /sdcard.
                consider(dir, if (idx < 3) 2 else 1)
            }
        }
        return results.sortedByDescending { it.lastModified }.take(40)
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
        val checkedImage = ensureProperEngine(rawImage)
        val image = if (checkedImage.settings.hostResolution && checkedImage.engine != Engine.GB) {
            val (hostW, hostH, hostDpi) = hostDisplayMetrics()
            checkedImage.copy(
                settings = checkedImage.settings.copy(
                    width = hostW,
                    height = hostH,
                    density = hostDpi
                )
            )
        } else {
            checkedImage
        }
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
