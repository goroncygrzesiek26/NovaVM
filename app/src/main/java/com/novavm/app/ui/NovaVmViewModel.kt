package com.novavm.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novavm.app.NovaVmApp
import com.novavm.app.data.BackgroundKeepAliveConfig
import com.novavm.app.data.DevicePresets
import com.novavm.app.data.DeviceSpoofConfig
import com.novavm.app.data.DeviceSpoofGenerator
import com.novavm.app.data.DownloadStatus
import com.novavm.app.data.GeoPoint
import com.novavm.app.data.GmsConfig
import com.novavm.app.data.ImportedRom
import com.novavm.app.data.OneKeyNewDeviceGenerator
import com.novavm.app.data.PinHashUtil
import com.novavm.app.data.PortForwardRule
import com.novavm.app.data.RomCatalogItem
import com.novavm.app.data.RomDownloadState
import com.novavm.app.data.RootXposedConfig
import com.novavm.app.data.RouteLoopMode
import com.novavm.app.data.VirtualLocationConfig
import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VirtualSensorConfig
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmBackendType
import com.novavm.app.data.VmBackupManager
import com.novavm.app.data.VmHardwareConfig
import com.novavm.app.data.VmPrivacyLockConfig
import com.novavm.app.data.VmProfile
import com.novavm.app.data.VmRepository
import com.novavm.app.engine.AemuImageSummary
import com.novavm.app.engine.AemuVmSettings
import com.novavm.app.engine.DiskImageInfo
import com.novavm.app.engine.HostCapabilities
import com.novavm.app.engine.HostPartitionItem
import com.novavm.app.engine.HostSystemCloner
import com.novavm.app.engine.HostSystemInfo
import com.novavm.app.engine.LocalFirmwareCandidate
import com.novavm.app.engine.NativeEngine
import com.novavm.app.engine.QmpConsoleEntry
import com.novavm.app.engine.QmpTerminalController
import com.novavm.app.engine.RuntimeCatalog
import com.novavm.app.engine.RuntimePackageItem
import com.novavm.app.engine.RuntimeSetupManager
import com.novavm.app.engine.RuntimeStatus
import com.novavm.app.engine.VmRuntimeState
import com.novavm.app.engine.VmStorageStats
import com.novavm.app.engine.VmTelemetryMonitor
import com.novavm.app.location.GeoMath
import com.novavm.app.location.RoutePlaybackState
import com.novavm.app.overlay.KeepAliveService
import com.novavm.app.transfer.HostAppExtractor
import com.novavm.app.transfer.HostAppInfo
import com.novavm.app.transfer.SharedFileInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** UI state for the 3-step Clone Host System (Experimental) wizard. */
data class HostCloneUiState(
    val hostInfo: HostSystemInfo = HostSystemInfo.collect(),
    val checkingRoot: Boolean = false,
    val rootChecked: Boolean = false,
    val rootGranted: Boolean = false,
    val scanningPartitions: Boolean = false,
    val partitions: List<HostPartitionItem> = emptyList(),
    val cloning: Boolean = false,
    val progress: Float = 0f,
    val stage: String = "",
    val startedAtMs: Long? = null,
    val error: String? = null,
    val clonedImage: AemuImageSummary? = null
)

/** Transient user-facing message rendered as a snackbar. */
data class UiMessage(
    val id: Long,
    val text: String,
    val isError: Boolean = false
)

/** Everything the create-VM wizard collects before persisting a profile. */
data class VmDraft(
    val name: String = "NovaVM VM",
    val architecture: VmArchitecture = VmArchitecture.ARM64,
    val backendType: VmBackendType = VmBackendType.AEMU,
    val romPath: String = "",
    val aemuImageId: String = "",
    val hardware: VmHardwareConfig = VmHardwareConfig(),
    val deviceSpoof: DeviceSpoofConfig = DeviceSpoofConfig(),
    val rootXposed: RootXposedConfig = RootXposedConfig(rootEnabled = true),
    val virtualLocation: VirtualLocationConfig = VirtualLocationConfig()
)

data class NovaUiState(
    val vms: List<VmProfile> = emptyList(),
    val runtimes: Map<String, VmRuntimeState> = emptyMap(),
    val capabilities: HostCapabilities = HostCapabilities.conservative(),
    val importedRoms: List<ImportedRom> = emptyList(),
    val aemuImages: List<AemuImageSummary> = emptyList(),
    val aemuSettings: Map<String, AemuVmSettings> = emptyMap(),
    val localFirmwareFiles: List<LocalFirmwareCandidate> = emptyList(),
    val qemuRuntimeReady: Boolean = false,
    val aemuImportProgress: Float? = null,
    val aemuImportStage: String = "",
    val aemuImportStartedAtMs: Long? = null,
    val romCatalog: List<RomCatalogItem> = emptyList(),
    val romProbes: Map<String, DiskImageInfo> = emptyMap(),
    val messages: List<UiMessage> = emptyList(),
    val selectedVmId: String? = null,
    val sharedFiles: List<SharedFileInfo> = emptyList(),
    val apkFiles: List<SharedFileInfo> = emptyList(),
    val adbInstallCommands: List<String> = emptyList(),
    val consoleLog: List<String> = emptyList(),
    val guestLogcat: List<String> = emptyList(),
    val guestLogcatBuffer: String = "main",
    val bootScriptPreview: String = "",
    val modules: List<String> = emptyList(),
    val gpsNmeaLines: List<String> = emptyList(),
    val gpsAdbCommand: String = "",
    val overlayGranted: Boolean = false,
    val loading: Boolean = false
) {
    val selectedVm: VmProfile? get() = vms.firstOrNull { it.id == selectedVmId }

    fun runtimeOf(vmId: String): VmRuntimeState? = runtimes[vmId]

    fun probeOf(romId: String): DiskImageInfo? = romProbes[romId]
}

/**
 * State holder for every Compose screen. All disk work runs on [Dispatchers.IO];
 * UI state is published through a single [StateFlow].
 */
class NovaVmViewModel(application: Application) : AndroidViewModel(application) {

    private val app: NovaVmApp = application as NovaVmApp
    private val messageIds = AtomicLong(0L)

    companion object {
        /** Guest-visible clipboard file the screen-off bridge polls. */
        const val CLIPBOARD_FILE_NAME = "clipboard.txt"

        const val PRIVACY_PIN_MIN_LENGTH = 4
        const val PRIVACY_PIN_MAX_LENGTH = 6

        /** Max QMP console history entries retained per VM to prevent unbounded growth. */
        const val QMP_HISTORY_LIMIT = 200
    }

    private val _state = MutableStateFlow(
        NovaUiState(
            capabilities = app.hostCapabilities,
            romCatalog = app.romRepository.catalog,
            overlayGranted = Settings.canDrawOverlays(application)
        )
    )
    val state: StateFlow<NovaUiState> = _state.asStateFlow()

    /** Live route playback map, mirrored from the process-wide [RouteSimulator]. */
    val routePlaybackStates: StateFlow<Map<String, RoutePlaybackState>> =
        app.routeSimulator.playbackStates

    // ------------------------------------------- runtime / downloads / console state

    /** Snapshot of installed QEMU runtime components, refreshed by [refreshRuntimeStatus]. */
    private val _runtimeStatus = MutableStateFlow(
        RuntimeStatus(
            qemuAarch64Path = null,
            qemuX86_64Path = null,
            qemuImgPath = null,
            uefiArm64Path = null,
            totalRuntimeBytes = 0L
        )
    )
    val runtimeStatus: StateFlow<RuntimeStatus> = _runtimeStatus.asStateFlow()

    /** Catalog ROM download progress, keyed by [RomCatalogItem.id]. */
    val romDownloads: StateFlow<Map<String, RomDownloadState>> = app.romDownloader.downloads

    /** Per-VM QMP/HMP console history, newest entries last. */
    private val _qmpHistory = MutableStateFlow<Map<String, List<QmpConsoleEntry>>>(emptyMap())
    val qmpHistory: StateFlow<Map<String, List<QmpConsoleEntry>>> = _qmpHistory.asStateFlow()

    /** Most recent storage telemetry snapshot for each VM. */
    private val _storageStats = MutableStateFlow<Map<String, VmStorageStats>>(emptyMap())
    val storageStats: StateFlow<Map<String, VmStorageStats>> = _storageStats.asStateFlow()

    /** State for the 3-step Clone Host System (Experimental) wizard. */
    private val _hostClone = MutableStateFlow(HostCloneUiState())
    val hostClone: StateFlow<HostCloneUiState> = _hostClone.asStateFlow()
    @Volatile
    private var activeHostCloner: HostSystemCloner? = null

    init {
        refresh()
        viewModelScope.launch { trackRomDownloads() }
        viewModelScope.launch {
            app.vmInstanceManager.states.collect { states ->
                _state.update { it.copy(runtimes = states.associateBy { state -> state.vmId }) }
            }
        }
        viewModelScope.launch {
            while (isActive) {
                val vmId = _state.value.selectedVmId
                if (vmId != null) {
                    val logs = runCatching { app.vmInstanceManager.consoleLog(vmId) }.getOrDefault(emptyList())
                    val selected = _state.value.selectedVm
                    val buffer = _state.value.guestLogcatBuffer
                    val logcat = if (selected != null && selected.aemuImageId.isNotBlank()) {
                        onDisk { app.aemuEngineAdapter.tailGuestLog(selected.aemuImageId, buffer) }
                    } else {
                        emptyList()
                    }
                    _state.update { it.copy(consoleLog = logs, guestLogcat = logcat) }
                }
                delay(1_400L)
            }
        }
    }

    // ------------------------------------------------------------- plumbing

    private fun toast(text: String, isError: Boolean = false) {
        val message = UiMessage(messageIds.incrementAndGet(), text, isError)
        _state.update { it.copy(messages = (it.messages + message).takeLast(4)) }
    }

    fun dismissMessage(id: Long) {
        _state.update { current -> current.copy(messages = current.messages.filterNot { it.id == id }) }
    }

    private fun io(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { error ->
                toast(error.message ?: error.javaClass.simpleName, isError = true)
            }
        }
    }

    private suspend fun <T> onDisk(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun displayName(uri: Uri): String {
        val resolver = app.contentResolver
        val queried = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "import.bin"
    }

    // ------------------------------------------------------------- loading

    fun refresh() {
        io {
            val profiles = onDisk { app.vmRepository.loadAll() }
            app.vmInstanceManager.refresh()
            val roms = onDisk { app.romRepository.imported() }
            val aemuImages = onDisk {
                runCatching { app.aemuEngineAdapter.listImages() }.getOrDefault(emptyList())
            }
            val aemuSettings = onDisk {
                runCatching { app.aemuEngineAdapter.listAllSettings() }.getOrNull()
            }
            val qemuReady = onDisk {
                runCatching { app.runtimeSetupManager.inspect().hasAnyQemu }.getOrDefault(false)
            }
            val probes = onDisk {
                roms.associate { rom -> rom.id to NativeEngine.probeDiskImage(rom.absolutePath) }
            }
            _state.update {
                it.copy(
                    vms = profiles,
                    importedRoms = roms,
                    aemuImages = aemuImages,
                    aemuSettings = if (aemuSettings != null && aemuSettings.isNotEmpty()) {
                        it.aemuSettings + aemuSettings
                    } else {
                        it.aemuSettings
                    },
                    qemuRuntimeReady = qemuReady,
                    romProbes = probes,
                    romCatalog = app.romRepository.catalog,
                    capabilities = app.hostCapabilities,
                    overlayGranted = Settings.canDrawOverlays(app),
                    loading = false
                )
            }
        }
    }

    fun refreshOverlayPermission() {
        _state.update { it.copy(overlayGranted = Settings.canDrawOverlays(app)) }
    }

    fun selectedProfile(vmId: String): VmProfile? =
        _state.value.vms.firstOrNull { it.id == vmId }

    // ------------------------------------------------------------- AEMU images

    fun setGuestLogcatBuffer(buffer: String) {
        _state.update { it.copy(guestLogcatBuffer = buffer) }
        val selected = _state.value.selectedVm ?: return
        if (selected.aemuImageId.isNotBlank()) {
            io {
                val lines = onDisk { app.aemuEngineAdapter.tailGuestLog(selected.aemuImageId, buffer) }
                _state.update { it.copy(guestLogcat = lines) }
            }
        }
    }

    fun scanLocalFirmwareFiles() {
        io {
            val found = onDisk {
                runCatching { app.aemuEngineAdapter.scanLocalFirmwareFiles() }.getOrDefault(emptyList())
            }
            _state.update { it.copy(localFirmwareFiles = found) }
        }
    }

    fun importAemuImage(uri: Uri) = importAemuImages(listOf(uri))

    fun importAemuImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val sources = uris.map { it to displayName(it) }
        runAemuImport(sources)
    }

    fun importAemuLocalFiles(files: List<LocalFirmwareCandidate>) {
        if (files.isEmpty()) return
        val sources = files.map { Uri.fromFile(File(it.path)) to it.name }
        runAemuImport(sources)
    }

    private fun runAemuImport(sources: List<Pair<Uri, String>>) {
        val label = if (sources.size == 1) sources.first().second else "${sources.size} files"
        val startMs = System.currentTimeMillis()
        _state.update {
            it.copy(
                aemuImportProgress = 0f,
                aemuImportStage = "Preparing $label…",
                aemuImportStartedAtMs = startMs
            )
        }
        io {
            try {
                val imported = onDisk {
                    app.aemuEngineAdapter.importImages(
                        sources = sources,
                        onProgress = { stage, progress ->
                            _state.update {
                                it.copy(
                                    aemuImportProgress = if (progress < 0f) -1f else progress.coerceIn(0f, 1f),
                                    aemuImportStage = stage
                                )
                            }
                        }
                    )
                }
                val images = onDisk { app.aemuEngineAdapter.listImages() }
                val settings = onDisk {
                    runCatching { app.aemuEngineAdapter.listAllSettings() }.getOrDefault(emptyMap())
                }
                _state.update {
                    it.copy(
                        aemuImages = images,
                        aemuSettings = it.aemuSettings + settings,
                        aemuImportProgress = null,
                        aemuImportStage = "",
                        aemuImportStartedAtMs = null
                    )
                }
                val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
                toast("Imported ${imported.name} (API ${imported.api}) in ${elapsedSec}s")
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        aemuImportProgress = null,
                        aemuImportStage = "",
                        aemuImportStartedAtMs = null
                    )
                }
                val msg = t.message ?: t.javaClass.simpleName
                val cancelled = msg.contains("cancel", ignoreCase = true)
                toast(if (cancelled) "Import cancelled" else "AEMU import failed: $msg", isError = !cancelled)
            }
        }
    }

    fun cancelAemuImport() {
        app.aemuEngineAdapter.cancelImport()
        _state.update { it.copy(aemuImportStage = "Cancelling import…") }
    }

    // ------------------------------------------------------------- Clone Host System

    fun resetHostCloneState() {
        if (!_hostClone.value.cloning) {
            _hostClone.value = HostCloneUiState(hostInfo = HostSystemInfo.collect())
        }
    }

    fun verifyHostRoot() {
        _hostClone.update { it.copy(checkingRoot = true, error = null) }
        io {
            val granted = onDisk { HostSystemCloner(app).checkRootAccess() }
            _hostClone.update {
                it.copy(
                    checkingRoot = false,
                    rootChecked = true,
                    rootGranted = granted,
                    error = if (granted) null else "Root (su) access denied or not available on this device"
                )
            }
            if (granted) {
                scanHostPartitions()
            }
        }
    }

    fun scanHostPartitions() {
        _hostClone.update { it.copy(scanningPartitions = true, error = null) }
        io {
            val found = onDisk { HostSystemCloner(app).scanPartitions() }
            _hostClone.update {
                it.copy(
                    scanningPartitions = false,
                    partitions = found,
                    error = if (found.isEmpty()) "No readable host system partitions found via su" else null
                )
            }
        }
    }

    fun startHostClone(
        imageName: String,
        selectedPartitions: List<HostPartitionItem>,
        importVendorServices: Boolean
    ) {
        if (_hostClone.value.cloning) return
        val startMs = System.currentTimeMillis()
        _hostClone.update {
            it.copy(
                cloning = true,
                progress = 0.01f,
                stage = "Starting host system clone…",
                startedAtMs = startMs,
                error = null,
                clonedImage = null
            )
        }
        io {
            val cloner = HostSystemCloner(app)
            activeHostCloner = cloner
            try {
                val created = onDisk {
                    cloner.cloneHostSystem(
                        imageName = imageName,
                        selectedPartitions = selectedPartitions,
                        importVendorServices = importVendorServices,
                        onProgress = { stage, prog ->
                            _hostClone.update { it.copy(stage = stage, progress = prog.coerceIn(0f, 1f)) }
                        }
                    )
                }
                val images = onDisk { app.aemuEngineAdapter.listImages() }
                val settings = onDisk {
                    runCatching { app.aemuEngineAdapter.listAllSettings() }.getOrDefault(emptyMap())
                }
                _state.update {
                    it.copy(
                        aemuImages = images,
                        aemuSettings = it.aemuSettings + settings
                    )
                }
                val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
                _hostClone.update {
                    it.copy(
                        cloning = false,
                        progress = 1f,
                        stage = "Cloned ${created.name} in ${elapsed}s",
                        startedAtMs = null,
                        clonedImage = created
                    )
                }
                toast("Host system cloned: ${created.name} (${elapsed}s)")
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                val wasCancelled = msg.contains("cancel", ignoreCase = true)
                _hostClone.update {
                    it.copy(
                        cloning = false,
                        startedAtMs = null,
                        stage = if (wasCancelled) "Cancelled" else "Clone failed",
                        error = if (wasCancelled) null else msg
                    )
                }
                toast(if (wasCancelled) "Host clone cancelled" else "Host clone failed: $msg", isError = !wasCancelled)
            } finally {
                if (activeHostCloner === cloner) activeHostCloner = null
            }
        }
    }

    fun cancelHostClone() {
        activeHostCloner?.cancel()
        _hostClone.update { it.copy(stage = "Cancelling clone…") }
    }

    fun factoryResetAemuImage(imageId: String) {
        toast("Wiping /data…")
        io {
            val ok = onDisk { app.aemuEngineAdapter.factoryResetImage(imageId) }
            if (ok) toast("Factory reset complete (/data wiped)") else toast("Factory reset failed", isError = true)
        }
    }

    fun cloneAemuImage(imageId: String) {
        val startMs = System.currentTimeMillis()
        _state.update {
            it.copy(
                aemuImportProgress = -1f,
                aemuImportStage = "Cloning image (clean /data)…",
                aemuImportStartedAtMs = startMs
            )
        }
        io {
            try {
                val cloned = onDisk {
                    app.aemuEngineAdapter.cloneImage(imageId) { stage ->
                        _state.update { it.copy(aemuImportStage = "Cloning: $stage") }
                    }
                }
                val images = onDisk { app.aemuEngineAdapter.listImages() }
                val settings = onDisk {
                    runCatching { app.aemuEngineAdapter.listAllSettings() }.getOrDefault(emptyMap())
                }
                _state.update {
                    it.copy(
                        aemuImages = images,
                        aemuSettings = it.aemuSettings + settings,
                        aemuImportProgress = null,
                        aemuImportStage = "",
                        aemuImportStartedAtMs = null
                    )
                }
                if (cloned != null) {
                    toast("Cloned image: ${cloned.name}")
                } else {
                    toast("Clone failed: image not found", isError = true)
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        aemuImportProgress = null,
                        aemuImportStage = "",
                        aemuImportStartedAtMs = null
                    )
                }
                toast("Clone failed: ${t.message ?: t.javaClass.simpleName}", isError = true)
            }
        }
    }

    fun hostDisplayMetrics(): Triple<Int, Int, Int> =
        app.aemuEngineAdapter.hostDisplayMetrics()

    fun loadAemuSettings(imageId: String): AemuVmSettings =
        _state.value.aemuSettings[imageId]
            ?: runCatching { app.aemuEngineAdapter.loadSettings(imageId) }.getOrNull()
            ?: AemuVmSettings()

    fun saveAemuSettings(vmId: String, imageId: String, settings: AemuVmSettings) {
        io {
            val saved = onDisk { app.aemuEngineAdapter.saveSettings(imageId, settings) }
            if (saved != null) {
                _state.update { it.copy(aemuSettings = it.aemuSettings + (imageId to saved)) }
                onDisk {
                    val profile = app.vmRepository.get(vmId)
                    if (profile != null) {
                        val hw = profile.hardware.copy(
                            width = saved.width.coerceIn(320, 4096),
                            height = saved.height.coerceIn(320, 4096),
                            dpi = saved.density.coerceIn(120, 640),
                            targetFps = saved.fbHz.coerceIn(15, 240),
                            ramMb = if (saved.ramMb >= 256) saved.ramMb.coerceIn(256, 32768) else profile.hardware.ramMb
                        )
                        app.vmRepository.update(profile.copy(hardware = hw))
                    }
                }
                refresh()
                toast("Saved AEMU settings (${saved.width}x${saved.height} @ ${saved.density} DPI — applies on next boot)")
            } else {
                toast("Failed to save AEMU settings", isError = true)
            }
        }
    }

    fun deleteAemuImage(imageId: String) {
        _state.update {
            it.copy(
                aemuImages = it.aemuImages.filterNot { img -> img.id == imageId },
                aemuSettings = it.aemuSettings - imageId
            )
        }
        toast("Deleting AEMU image…")
        io {
            val ok = onDisk { app.aemuEngineAdapter.deleteImage(imageId) }
            val images = onDisk { app.aemuEngineAdapter.listImages() }
            _state.update { it.copy(aemuImages = images) }
            if (ok) toast("Deleted AEMU image") else toast("Failed to delete image", isError = true)
        }
    }

    fun createVmFromAemuImage(image: AemuImageSummary, onCreated: (String) -> Unit = {}) {
        val arch = if (image.abi.contains("x86", ignoreCase = true)) {
            VmArchitecture.X86_64
        } else {
            VmArchitecture.ARM64
        }
        createVm(
            draft = VmDraft(
                name = image.name.ifBlank { "Android ${image.release}" },
                architecture = arch,
                backendType = VmBackendType.AEMU,
                aemuImageId = image.id
            ),
            onCreated = onCreated
        )
    }

    // ------------------------------------------------------------- creation

    fun createVm(draft: VmDraft, onCreated: (String) -> Unit = {}) {
        _state.update { it.copy(loading = true) }
        io {
            val profileId = onDisk {
                val created = app.vmInstanceManager.createProfile(
                    name = draft.name.ifBlank { "NovaVM VM" },
                    architecture = draft.architecture,
                    backendType = draft.backendType,
                    hardware = draft.hardware,
                    deviceSpoof = draft.deviceSpoof,
                    rootXposed = draft.rootXposed,
                    virtualLocation = draft.virtualLocation,
                    aemuImageId = draft.aemuImageId
                )
                if (draft.backendType != VmBackendType.AEMU) {
                    ensureDisk(created)
                }
                val romPath = draft.romPath
                app.vmRepository.update(created.copy(romPath = romPath, aemuImageId = draft.aemuImageId))
                app.rootXposedConfiguratorFor(created.id).writeAll(
                    draft.rootXposed,
                    draft.deviceSpoof,
                    draft.hardware,
                    created.name,
                    draft.virtualLocation
                )
                if (draft.virtualLocation.enabled) {
                    app.vmInstanceManager.syncVirtualLocation(created.id, "create")
                }
                app.setActiveVm(created.id)
                created.id
            }
            app.vmInstanceManager.refresh()
            refresh()
            selectVm(profileId)
            _state.update { it.copy(loading = false) }
            toast("VM created")
            onCreated(profileId)
        }
    }

    fun quickCreateDefaultVm(onCreated: (String) -> Unit = {}) {
        _state.update { it.copy(loading = true) }
        io {
            val profileId = onDisk {
                val created = app.createDefaultVm()
                ensureDisk(created)
                created.id
            }
            app.vmInstanceManager.refresh()
            refresh()
            selectVm(profileId)
            _state.update { it.copy(loading = false) }
            toast("Default VM created")
            onCreated(profileId)
        }
    }

    private fun ensureDisk(profile: VmProfile) {
        val disk = File(profile.diskImagePath)
        if (disk.isFile && disk.length() > 0L) return
        val sizeMb = profile.hardware.diskSizeGb.toLong() * 1024L
        NativeEngine.createEmptyRawImage(disk.absolutePath, sizeMb)
    }

    fun cloneVm(vmId: String) {
        io {
            val clone = onDisk {
                val sourceDisk = app.vmRepository.get(vmId)?.diskImagePath?.let { File(it) }
                // Only stream the disk when it is small enough to copy quickly;
                // multi-gigabyte sparse images are re-created instead.
                val copyDisk = sourceDisk != null &&
                    sourceDisk.isFile &&
                    sourceDisk.length() in 1L..(256L * 1024L * 1024L)
                val created = app.vmRepository.clone(vmId, copyDisk = copyDisk)
                created?.let { ensureDisk(it) }
                created
            }
            if (clone == null) {
                toast("Clone failed: VM not found", isError = true)
                return@io
            }
            app.vmInstanceManager.refresh()
            app.vmInstanceManager.appendConsole(clone.id, "Cloned from $vmId")
            app.setActiveVm(clone.id)
            refresh()
            toast("Cloned as ${clone.name}")
        }
    }

    fun deleteVm(vmId: String) {
        io {
            // Tear the playback down *before* the profile disappears: after the
            // deletion `stopAndReset` can no longer resolve the profile, and a
            // leftover ticker would resurrect the deleted VM's GPS state.
            app.routeSimulator.forget(vmId)
            val removed = onDisk { app.vmInstanceManager.deleteProfile(vmId) }
            if (_state.value.selectedVmId == vmId) {
                _state.update { it.copy(selectedVmId = null, sharedFiles = emptyList(), consoleLog = emptyList()) }
            }
            // Discard console history and telemetry for the deleted VM to avoid leaks.
            _qmpHistory.update { it - vmId }
            _storageStats.update { it - vmId }
            refresh()
            toast(if (removed) "VM deleted" else "Delete failed", isError = !removed)
        }
    }

    // ------------------------------------------------------------- lifecycle

    fun startVm(vmId: String) {
        io {
            val started = app.vmInstanceManager.start(vmId)
            if (started) {
                app.setActiveVm(vmId)
                app.vmInstanceManager.appendConsole(vmId, "display requested: VNC 127.0.0.1:${selectedProfile(vmId)?.vncPort ?: 5901}")
            }
            _state.update {
                it.copy(runtimes = app.vmInstanceManager.states.value.associateBy { s -> s.vmId })
            }
            toast(if (started) "VM started" else "VM is already running", isError = !started)
        }
    }

    fun stopVm(vmId: String) {
        io {
            val stopped = app.vmInstanceManager.stop(vmId)
            // A stopped VM must not keep ticking: the simulator would otherwise
            // keep rewriting the profile and re-syncing NMEA for a dead instance.
            if (stopped) app.routeSimulator.stopAndReset(vmId)
            _state.update {
                it.copy(runtimes = app.vmInstanceManager.states.value.associateBy { s -> s.vmId })
            }
            toast(if (stopped) "VM stopped" else "VM is already stopped", isError = !stopped)
        }
    }

    fun pauseVm(vmId: String) {
        io {
            val paused = app.vmInstanceManager.pause(vmId)
            _state.update {
                it.copy(runtimes = app.vmInstanceManager.states.value.associateBy { s -> s.vmId })
            }
            toast(if (paused) "VM paused" else "Cannot pause in current state", isError = !paused)
        }
    }

    fun resumeVm(vmId: String) {
        io {
            val resumed = app.vmInstanceManager.resume(vmId)
            _state.update {
                it.copy(runtimes = app.vmInstanceManager.states.value.associateBy { s -> s.vmId })
            }
            toast(if (resumed) "VM resumed" else "Cannot resume in current state", isError = !resumed)
        }
    }

    fun toggleRunning(vmId: String) {
        val runtime = _state.value.runtimeOf(vmId)
        if (runtime?.status == com.novavm.app.data.VmStatus.RUNNING ||
            runtime?.status == com.novavm.app.data.VmStatus.STARTING ||
            runtime?.status == com.novavm.app.data.VmStatus.PAUSED ||
            runtime?.status == com.novavm.app.data.VmStatus.CONSOLE_ONLY
        ) {
            stopVm(vmId)
        } else {
            startVm(vmId)
        }
    }

    // ------------------------------------------------------------- config

    fun saveHardware(vmId: String, hardware: VmHardwareConfig) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            onDisk { app.vmRepository.update(profile.copy(hardware = hardware)) }
            regenerateBootFiles(profile.copy(hardware = hardware))
            refresh()
            reloadSelected()
            toast("Hardware config saved")
        }
    }

    fun saveDeviceSpoof(vmId: String, spoof: DeviceSpoofConfig) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            onDisk { app.vmRepository.update(profile.copy(deviceSpoof = spoof)) }
            regenerateBootFiles(profile.copy(deviceSpoof = spoof))
            refresh()
            reloadSelected()
            toast("Device fingerprint updated")
        }
    }

    fun saveRootXposed(vmId: String, config: RootXposedConfig) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            onDisk { app.vmRepository.update(profile.copy(rootXposed = config)) }
            regenerateBootFiles(profile.copy(rootXposed = config))
            refresh()
            reloadSelected()
            toast("Root / Xposed config saved")
        }
    }

    private fun regenerateBootFiles(profile: VmProfile) {
        runCatching {
            app.rootXposedConfiguratorFor(profile.id).writeAll(
                config = profile.rootXposed,
                spoof = profile.deviceSpoof,
                hardware = profile.hardware,
                profileName = profile.name,
                virtualLocation = profile.virtualLocation,
                // Keeps shared/novavm_vmos_ext.sh in step with the profile too.
                vmos = profile.vmosBundle()
            )
        }
    }

    // ------------------------------------------------------ VMOS parity suite

    /** Host apps offered by the "Import Host App" segment on the transfer screen. */
    private val _hostApps = MutableStateFlow<List<HostAppInfo>>(emptyList())
    val hostApps: StateFlow<List<HostAppInfo>> = _hostApps.asStateFlow()

    /** Screen-off keep-alive service state, mirrored for the home banner and HUD. */
    val keepAliveRunning: StateFlow<Boolean> = KeepAliveService.isRunning

    private val backupManager = VmBackupManager()

    /**
     * One-key new device: resets both [DeviceSpoofConfig] (IMEI / Android ID / Wi-Fi MAC) and
     * [ExtendedDeviceIdentity] (IMSI / ICCID / GAID / serial / carrier / BSSID / Bluetooth MAC),
     * persists the profile, and regenerates guest boot scripts.
     */
    fun oneKeyNewDevice(vmId: String) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val (spoof, identity) = OneKeyNewDeviceGenerator.generateFullDeviceIdentity(
                profile.deviceSpoof
            )
            val updated = profile.copy(
                deviceSpoof = spoof.copy(presetName = profile.deviceSpoof.presetName),
                extendedIdentity = identity
            )
            onDisk { app.vmRepository.update(updated) }
            regenerateBootFiles(updated)
            refresh()
            reloadSelected()
            toast("New device identity applied")
        }
    }

    fun updateGms(vmId: String, gms: GmsConfig) {
        saveFeatureConfig(vmId, "Google Services config updated") { it.copy(gms = gms) }
    }

    fun updateSensors(vmId: String, sensors: VirtualSensorConfig) {
        saveFeatureConfig(vmId, "Virtual sensor config updated") { it.copy(sensors = sensors) }
    }

    /**
     * Persists the keep-alive preferences and mirrors
     * [BackgroundKeepAliveConfig.screenOffKeepAlive] onto the foreground service:
     * the first VM opting in starts it, turning the last one off stops it.
     */
    fun updateKeepAlive(vmId: String, keepAlive: BackgroundKeepAliveConfig) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val updated = profile.copy(keepAlive = keepAlive)
            onDisk { app.vmRepository.update(updated) }
            regenerateBootFiles(updated)
            val profiles = _state.value.vms.map { if (it.id == vmId) updated else it }
            syncKeepAliveService(profiles)
            refresh()
            reloadSelected()
            toast(if (keepAlive.screenOffKeepAlive) "Screen-off keep-alive enabled" else "Screen-off keep-alive disabled")
        }
    }

    fun setPrivacyPin(vmId: String, pin: String) {
        val normalized = pin.trim()
        val validLength = normalized.length in PRIVACY_PIN_MIN_LENGTH..PRIVACY_PIN_MAX_LENGTH
        if (!validLength || normalized.any { !it.isDigit() }) {
            toast("Privacy PIN must be 4-6 digits", isError = true)
            return
        }
        saveFeatureConfig(vmId, "Privacy PIN set") { profile ->
            profile.copy(
                privacyLock = VmPrivacyLockConfig(
                    enabled = true,
                    pinHash = PinHashUtil.hashPin(normalized)
                )
            )
        }
    }

    fun disablePrivacyLock(vmId: String) {
        saveFeatureConfig(vmId, "Privacy lock disabled") {
            it.copy(privacyLock = VmPrivacyLockConfig())
        }
    }

    /** Verifies a PIN against the in-memory profile; no disk read on the UI thread. */
    fun verifyPrivacyPin(vmId: String, pin: String): Boolean {
        val profile = _state.value.vms.firstOrNull { it.id == vmId } ?: return false
        val lock = profile.privacyLock
        if (!lock.enabled || lock.pinHash.isBlank()) return false
        return PinHashUtil.verifyPin(pin.trim(), lock.pinHash)
    }

    fun refreshHostApps(includeSystem: Boolean = false) {
        io {
            val installed = onDisk {
                HostAppExtractor.listInstalledApps(app, includeSystem = includeSystem)
            }
            _hostApps.value = installed
        }
    }

    /**
     * Extracts [hostApp]'s base APK into the VM share on [Dispatchers.IO] and
     * refreshes the staged-APK listing.
     */
    fun importHostAppToVm(vmId: String, app: HostAppInfo) {
        val novaApp = this.app
        io {
            val staged = onDisk {
                HostAppExtractor.extractApkToVm(app, novaApp.transferManagerFor(vmId))
            }
            novaApp.vmInstanceManager.appendConsole(
                vmId,
                "[ OK ] host app staged: ${app.packageName} -> ${staged.name}"
            )
            reloadSelected()
            toast("Host app imported: ${app.appName}")
        }
    }

    /** Full VM backup export: writes a `.nvmbak` (ZIP) archive to the user-selected URI. */
    fun exportVmBackup(vmId: String, uri: Uri) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val summary = onDisk {
                val output = app.contentResolver.openOutputStream(uri)
                    ?: error("Unable to write backup file")
                output.use {
                    backupManager.exportVmToZip(
                        profile = profile,
                        vmDir = app.vmRepository.vmDir(vmId),
                        outputStream = it
                    )
                }
            }
            toast("Backup exported: ${summary.fileCount} files · ${summary.totalBytes / 1024} KB")
        }
    }

    /** Full VM backup import: restores a `.nvmbak` archive into a new VM. */
    fun importVmBackup(uri: Uri) {
        io {
            val imported = onDisk {
                val input = app.contentResolver.openInputStream(uri)
                    ?: error("Unable to read backup file")
                input.use { backupManager.importVmFromZip(it, app.vmRepository) }
            }
            app.vmInstanceManager.refresh()
            refresh()
            selectVm(imported.id)
            toast("Backup imported: ${imported.displayName}")
        }
    }

    /**
     * Writes [text] to `shared/clipboard.txt`, the file the guest-side bridge
     * polls so the VM clipboard follows the host clipboard.
     *
     * An empty host clipboard is a no-op: overwriting the guest clipboard file
     * with zero bytes would silently wipe whatever the guest had copied.
     */
    fun syncHostClipboardToVm(vmId: String, text: String) {
        if (text.isEmpty()) {
            toast("Host clipboard is empty; nothing synced", isError = true)
            return
        }
        io {
            val target = onDisk {
                app.transferManagerFor(vmId).importFile(
                    input = text.toByteArray(Charsets.UTF_8).inputStream(),
                    fileName = CLIPBOARD_FILE_NAME
                )
            }
            app.vmInstanceManager.appendConsole(
                vmId,
                "[ OK ] clipboard synced to shared/${target.name}"
            )
            reloadSelected()
            toast("Host clipboard synced to VM")
        }
    }

    /** Applies [transform] to the stored profile and re-syncs every guest artifact. */
    private fun saveFeatureConfig(
        vmId: String,
        message: String,
        transform: (VmProfile) -> VmProfile
    ) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val updated = transform(profile)
            onDisk { app.vmRepository.update(updated) }
            regenerateBootFiles(updated)
            refresh()
            reloadSelected()
            toast(message)
        }
    }

    /** Starts or stops [KeepAliveService] so it tracks the given profiles. */
    private fun syncKeepAliveService(profiles: List<VmProfile>) {
        val wanted = profiles.any { it.keepAlive.screenOffKeepAlive }
        if (wanted) {
            val running = _state.value.runtimes.values.count { it.isRunning }
            KeepAliveService.start(app, running)
        } else {
            KeepAliveService.stop(app)
        }
    }

    /** Manual "Stop Keep-Alive" from the home banner / display HUD. */
    fun stopKeepAliveService() {
        KeepAliveService.stop(app)
        toast("Screen-off keep-alive stopped")
    }

    // ------------------------------------------------------- virtual location

    /**
     * Persists a new mock GPS configuration, regenerates the guest scripts and
     * re-syncs `novavm_gps.nmea` / `apply_location.sh`.
     */
    fun updateVirtualLocation(vmId: String, config: VirtualLocationConfig) {
        saveVirtualLocation(vmId, config, toastText = "Virtual location updated")
    }

    /**
     * Steps the current fix [distanceMeters] along [bearingDegrees] and syncs the
     * guest artifacts immediately (D-Pad / joystick input).
     */
    fun nudgeVirtualLocation(vmId: String, bearingDegrees: Float, distanceMeters: Float) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val gps = profile.virtualLocation
            val point = GeoMath.stepPosition(
                gps.latitude,
                gps.longitude,
                bearingDegrees.toDouble(),
                distanceMeters.toDouble()
            )
            val updated = gps.copy(
                enabled = true,
                latitude = point.latitude,
                longitude = point.longitude,
                bearingDegrees = normalizeBearing(bearingDegrees)
            )
            applyVirtualLocation(profile, updated)
        }
    }

    private fun saveVirtualLocation(
        vmId: String,
        config: VirtualLocationConfig,
        toastText: String
    ) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            applyVirtualLocation(
                profile,
                config.copy(
                    latitude = GeoMath.clampLat(config.latitude),
                    longitude = GeoMath.normalizeLon(config.longitude)
                )
            )
            toast(toastText)
        }
    }

    private suspend fun applyVirtualLocation(profile: VmProfile, config: VirtualLocationConfig) {
        val updated = profile.copy(virtualLocation = config)
        onDisk { app.vmRepository.update(updated) }
        regenerateBootFiles(updated)
        onDisk { app.vmInstanceManager.syncVirtualLocation(profile.id, "update") }
        refresh()
        reloadSelected()
    }

    private fun normalizeBearing(bearing: Float): Float {
        var value = bearing % 360f
        if (value < 0f) value += 360f
        return value
    }

    // -------------------------------------------- map picking & route playback

    /** Teleports the mock fix to a coordinate tapped on the interactive map. */
    fun pickMapLocation(vmId: String, point: GeoPoint) {
        io {
            val found = mutateGps(vmId) { gps ->
                gps.copy(
                    enabled = true,
                    latitude = GeoMath.clampLat(point.latitude),
                    longitude = GeoMath.normalizeLon(point.longitude),
                    presetName = "Map Pin"
                )
            }
            if (found) toast("Location updated from map pin")
        }
    }

    /** Appends a waypoint tapped while in Plan Route mode. */
    fun addRouteWaypoint(vmId: String, point: GeoPoint) {
        io {
            val found = mutateGps(vmId) { gps ->
                val waypoint = GeoPoint(
                    latitude = GeoMath.clampLat(point.latitude),
                    longitude = GeoMath.normalizeLon(point.longitude),
                    altitude = gps.altitude,
                    label = "Waypoint ${gps.routeWaypoints.size + 1}"
                )
                gps.copy(
                    enabled = true,
                    mode = VirtualLocationMode.ROUTE_WALK,
                    routeWaypoints = gps.routeWaypoints + waypoint
                )
            }
            if (found) toast("Waypoint added")
        }
    }

    fun removeRouteWaypoint(vmId: String, index: Int) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val waypoints = profile.virtualLocation.routeWaypoints
            if (index !in waypoints.indices) {
                toast("No waypoint to remove", isError = true)
                return@io
            }
            applyVirtualLocation(
                profile,
                profile.virtualLocation.copy(
                    routeWaypoints = waypoints.filterIndexed { i, _ -> i != index }
                )
            )
            toast("Waypoint removed")
        }
    }

    fun clearRouteWaypoints(vmId: String) {
        io {
            val found = mutateGps(vmId) { gps ->
                gps.copy(
                    routeWaypoints = emptyList(),
                    mode = VirtualLocationMode.STATIC
                )
            }
            if (found) {
                app.routeSimulator.forget(vmId)
                toast("Route cleared")
            }
        }
    }

    /** Six-point closed demo loop around the current fix, for one-tap testing. */
    fun generateSampleRoute(vmId: String) {
        io {
            val found = mutateGps(vmId) { gps ->
                gps.copy(
                    enabled = true,
                    mode = VirtualLocationMode.ROUTE_WALK,
                    routeWaypoints = GeoMath.generateSampleLoopRoute(
                        centerLat = gps.latitude,
                        centerLon = gps.longitude,
                        radiusMeters = 300.0
                    )
                )
            }
            if (found) {
                app.routeSimulator.stopAndReset(vmId)
                toast("Sample route generated (6 waypoints)")
            }
        }
    }

    fun setRouteLoopMode(vmId: String, mode: RouteLoopMode) {
        io {
            val found = mutateGps(vmId) { it.copy(loopMode = mode) }
            if (found) toast("Loop mode updated")
        }
    }

    fun setRouteSpeed(vmId: String, speedMps: Float) {
        io {
            val found = mutateGps(vmId) {
                it.copy(speedMps = speedMps.coerceIn(0.5f, 35f))
            }
            if (found) toast("Simulation speed updated")
        }
    }

    fun startRouteSimulation(vmId: String) {
        if (app.routeSimulator.start(vmId)) {
            toast("Route simulation started")
            refreshConsole(vmId)
        } else {
            toast("Please add at least 2 waypoints first", isError = true)
        }
    }

    fun pauseRouteSimulation(vmId: String) {
        val paused = app.routeSimulator.pause(vmId)
        toast(if (paused) "Route simulation paused" else "No active route playback", isError = !paused)
    }

    fun resetRouteSimulation(vmId: String) {
        app.routeSimulator.stopAndReset(vmId)
        toast("Route simulation reset")
    }

    private suspend fun mutateGps(
        vmId: String,
        transform: (VirtualLocationConfig) -> VirtualLocationConfig
    ): Boolean {
        val profile = onDisk { app.vmRepository.get(vmId) }
        if (profile == null) {
            toast("VM not found", isError = true)
            return false
        }
        applyVirtualLocation(profile, transform(profile.virtualLocation))
        return true
    }

    // ------------------------------------------------------------- snapshots

    fun createSnapshot(vmId: String, name: String) {
        io {
            val snapshot = onDisk {
                app.vmInstanceManager.takeSnapshot(vmId, name.ifBlank { "Snapshot" })
            }
            refresh()
            reloadSelected()
            toast(if (snapshot != null) "Snapshot created" else "Failed to create snapshot", isError = snapshot == null)
        }
    }

    fun restoreSnapshot(vmId: String, snapshotId: String) {
        io {
            val restored = app.vmInstanceManager.restoreSnapshot(vmId, snapshotId)
            refresh()
            reloadSelected()
            toast(if (restored) "Restoring snapshot" else "Snapshot not found", isError = !restored)
        }
    }

    fun deleteSnapshot(vmId: String, snapshotId: String) {
        io {
            val deleted = onDisk { app.vmInstanceManager.deleteSnapshot(vmId, snapshotId) }
            refresh()
            reloadSelected()
            toast(if (deleted) "Snapshot deleted" else "Failed to delete snapshot", isError = !deleted)
        }
    }

    // ------------------------------------------------------------- ROMs

    fun importRom(uri: Uri, architecture: VmArchitecture) {
        _state.update { it.copy(loading = true) }
        io {
            try {
                val name = displayName(uri)
                val rom = onDisk {
                    // `use {}` guarantees the SAF descriptor is released even when
                    // the copy throws, which otherwise leaks an fd per attempt.
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("Unable to read selected file")
                    input.use {
                        app.romRepository.importRom(
                            input = it,
                            fileName = name,
                            displayName = name,
                            architecture = architecture
                        )
                    }
                }
                val probe = onDisk { NativeEngine.probeDiskImage(rom.absolutePath) }
                _state.update {
                    it.copy(
                        importedRoms = it.importedRoms + rom,
                        romProbes = it.romProbes + (rom.id to probe),
                        loading = false
                    )
                }
                toast("ROM imported: ${rom.displayName}")
            } catch (error: IllegalArgumentException) {
                toast(error.message ?: "Unsupported ROM file", isError = true)
            } catch (error: Exception) {
                toast(
                    "Import failed: ${error.message ?: error.javaClass.simpleName}",
                    isError = true
                )
            } finally {
                // Failure path: never leave the wizard stuck behind a spinner.
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun deleteRom(romId: String) {
        io {
            val deleted = onDisk { app.romRepository.delete(romId) }
            refresh()
            toast(if (deleted) "ROM deleted" else "Failed to delete ROM", isError = !deleted)
        }
    }

    /**
     * One-tap VM creation: creates a VM bound to a local ROM's path and architecture.
     *
     * Only sets `romPath` and `architecture`; hardware and device fingerprint use defaults
     * and can be customized later on the VM detail screen.
     */
    fun createVmFromRom(rom: ImportedRom) {
        _state.update { it.copy(loading = true) }
        io {
            try {
                val profileId = onDisk {
                    val created = app.vmInstanceManager.createProfile(
                        name = "${rom.displayName} VM",
                        architecture = rom.architecture,
                        backendType = VmBackendType.AUTO,
                        hardware = VmHardwareConfig(
                            cpuCores = app.hostCapabilities.cpuCores.coerceIn(1, 8).coerceAtLeast(2),
                            ramMb = app.hostCapabilities.recommendedRamMb.coerceIn(1024, 8192)
                        ),
                        deviceSpoof = DeviceSpoofGenerator.forPreset(DevicePresets.pixel8Pro),
                        rootXposed = RootXposedConfig(rootEnabled = true)
                    )
                    ensureDisk(created)
                    app.vmRepository.update(created.copy(romPath = rom.absolutePath))
                    app.setActiveVm(created.id)
                    created.id
                }
                app.vmInstanceManager.refresh()
                refresh()
                selectVm(profileId)
                toast("VM created from ${rom.displayName}")
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    // --------------------------------------------------------- runtime environment

    /** Rescans `runtime/bin` and `runtime/firmware` to refresh all four component states. */
    fun refreshRuntimeStatus() {
        io { inspectRuntime() }
    }

    /** Reads runtime status into [runtimeStatus]; falls back to all-missing on error. */
    private suspend fun inspectRuntime(): RuntimeStatus {
        val status = onDisk { runCatching { app.runtimeSetupManager.inspect() } }
            .getOrElse {
                RuntimeStatus(
                    qemuAarch64Path = null,
                    qemuX86_64Path = null,
                    qemuImgPath = null,
                    uefiArm64Path = null,
                    totalRuntimeBytes = 0L
                )
            }
        _runtimeStatus.value = status
        return status
    }

    /** Imports a runtime `.zip` archive; allowlist and Zip-Slip checks are enforced by the installer. */
    fun importRuntimeZip(uri: Uri) {
        _state.update { it.copy(loading = true) }
        io {
            try {
                val created = onDisk {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("Unable to read selected runtime archive")
                    // `use {}` guarantees the SAF descriptor is released even on import failure.
                    input.use { app.runtimeSetupManager.importRuntimeArchive(it) }
                }
                inspectRuntime()
                toast(
                    text = if (created.isEmpty()) {
                        "No recognized runtime components found in archive"
                    } else {
                        "Imported ${created.size} runtime components"
                    },
                    isError = created.isEmpty()
                )
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    /** Imports a single QEMU binary or UEFI firmware; [targetName] must be in the allowlist. */
    fun importQemuBinary(uri: Uri, targetName: String) {
        val name = targetName.trim()
        if (name !in RuntimeSetupManager.ALLOWED_NAMES) {
            toast("Unsupported runtime filename: ${name.ifBlank { "(empty)" }}", isError = true)
            return
        }
        _state.update { it.copy(loading = true) }
        io {
            try {
                val target = onDisk {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("Unable to read selected file")
                    input.use { app.runtimeSetupManager.importBinary(it, name) }
                }
                inspectRuntime()
                toast("Imported ${target.name}")
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    /**
     * Downloads a runtime catalog package (QEMU emulator / UEFI firmware / runtime bundle).
     *
     * Reuses the [com.novavm.app.data.RomDownloader] pipeline (`.part` resume, redirects,
     * HTML error detection, mirror fallback), saves under `runtime/downloads/`, and auto-installs
     * via [RuntimeSetupManager.importRuntimeArchive] or [RuntimeSetupManager.importBinary] before
     * refreshing the four status pills.
     */
    fun downloadRuntimePackage(item: RuntimePackageItem) {
        app.romDownloader.startRuntimeDownload(
            item = item,
            runtimeDir = app.runtimeSetupManager.runtimeDir
        ) { file ->
            // Callback runs on the downloader's IO coroutine; hop back to viewModelScope for UI state.
            viewModelScope.launch { installDownloadedRuntime(item, file) }
        }
    }

    /** Hands a downloaded runtime file to the installer and notifies the user of the outcome. */
    private suspend fun installDownloadedRuntime(item: RuntimePackageItem, file: File) {
        runCatching {
            val created = onDisk {
                file.inputStream().use { input ->
                    if (item.isArchive) {
                        app.runtimeSetupManager.importRuntimeArchive(input)
                    } else {
                        listOf(app.runtimeSetupManager.importBinary(input, item.targetFileName))
                    }
                }
            }
            inspectRuntime()
            if (created.isEmpty()) {
                toast("No recognized components in runtime package", isError = true)
            } else {
                toast("Runtime installed: ${item.name}")
            }
        }.onFailure { error ->
            toast(
                text = error.message ?: error.javaClass.simpleName,
                isError = true
            )
        }
    }

    /**
     * Scans common local directories for existing QEMU binaries / UEFI firmware and imports them.
     *
     * Scans `/sdcard/Download`, the app's external files directory, and Termux's
     * `/data/data/com.termux/files/usr/bin`. Missing or inaccessible directories are skipped.
     */
    fun scanAndImportLocalRuntime() {
        _state.update { it.copy(loading = true) }
        io {
            try {
                val searchDirs = listOfNotNull(
                    File("/sdcard/Download"),
                    app.getExternalFilesDir(null),
                    File("/data/data/com.termux/files/usr/bin")
                )
                val found = onDisk { RuntimeCatalog.scanDirectoriesForRuntime(searchDirs) }
                if (found.isEmpty()) {
                    toast(
                        text = "No QEMU binaries found in common directories; download online or import manually",
                        isError = true
                    )
                    return@io
                }

                var imported = 0
                val failures = mutableListOf<String>()
                onDisk {
                    found.forEach { candidate ->
                        runCatching {
                            candidate.file.inputStream().use { input ->
                                app.runtimeSetupManager.importBinary(input, candidate.targetName)
                            }
                        }.onSuccess {
                            imported++
                        }.onFailure { error ->
                            failures += "${candidate.targetName} (${error.message ?: "import failed"})"
                        }
                    }
                }
                inspectRuntime()
                toast(
                    text = if (imported == 0) {
                        "Detected ${found.size} files, but none imported: ${failures.joinToString("; ")}"
                    } else {
                        "Found ${found.size} runtime components, imported $imported"
                    },
                    isError = imported == 0
                )
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    // --------------------------------------------------------- ROM downloads

    /** Starts or resumes a catalog ROM download and registers it in the library upon completion. */
    fun startRomDownload(item: RomCatalogItem) {
        app.romDownloader.startDownload(item, app.romRepository)
    }

    /** Cancels an active download and discards partial data. */
    fun cancelRomDownload(catalogId: String) {
        app.romDownloader.cancel(catalogId)
    }

    /** Merges completed downloads into the UI list so the user doesn't have to import manually. */
    private suspend fun trackRomDownloads() {
        val handled = mutableSetOf<String>()
        app.romDownloader.downloads.collect { downloads ->
            val finished = downloads
                .filterValues { it.status == DownloadStatus.COMPLETED }
                .keys
                .filterNot { it in handled }
            if (finished.isEmpty()) return@collect
            handled += finished
            refreshImportedRoms()
        }
    }

    private suspend fun refreshImportedRoms() {
        val roms = onDisk { app.romRepository.imported() }
        val probes = onDisk {
            roms.associate { rom -> rom.id to NativeEngine.probeDiskImage(rom.absolutePath) }
        }
        _state.update { it.copy(importedRoms = roms, romProbes = probes) }
    }

    // --------------------------------------------------------- port forwarding

    /** Adds a port-forwarding rule; a matching id overwrites and re-enables the existing rule. */
    fun addPortForward(vmId: String, rule: PortForwardRule) {
        val invalid = rule.validationMessage()
        if (invalid != null) {
            toast(invalid, isError = true)
            return
        }
        mutatePortForwards(vmId, "Port forward added: ${rule.label}") { rules ->
            if (rules.any { it.id == rule.id }) {
                rules.map { existing ->
                    if (existing.id == rule.id) rule.copy(enabled = true) else existing
                }
            } else {
                rules + rule
            }
        }
    }

    fun removePortForward(vmId: String, ruleId: String) {
        mutatePortForwards(vmId, "Port forward removed") { rules ->
            rules.filterNot { it.id == ruleId }
        }
    }

    fun togglePortForward(vmId: String, ruleId: String) {
        mutatePortForwards(vmId, "Port forward updated") { rules ->
            rules.map { rule ->
                if (rule.id == ruleId) rule.copy(enabled = !rule.enabled) else rule
            }
        }
    }

    /** Shared mutation path for port-forward rules: persists, refreshes list and selection. */
    private fun mutatePortForwards(
        vmId: String,
        message: String,
        transform: (List<PortForwardRule>) -> List<PortForwardRule>
    ) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val updated = profile.copy(portForwards = transform(profile.portForwards))
            onDisk { app.vmRepository.update(updated) }
            refresh()
            if (_state.value.selectedVmId == vmId) reloadSelected()
            toast(message)
        }
    }

    // ------------------------------------------------- port forwarding / QMP console

    /** Short id for custom rules (presets use fixed ids from [com.novavm.app.data.PortForwardPresets]). */
    fun newRuleId(): String = UUID.randomUUID().toString().take(8)

    /**
     * Executes an HMP command.
     *
     * Routes over QMP when a live QEMU process is running; otherwise [QmpTerminalController]
     * returns an offline diagnostic entry. Both are appended to [qmpHistory].
     */
    fun executeQmpCommand(vmId: String, rawCommand: String) {
        io {
            val runtime = app.vmInstanceManager.state(vmId)
            val live = runtime != null && runtime.isRunning && runtime.pid > 0
            val qmpPort = onDisk { app.vmRepository.get(vmId)?.qmpPort }
                ?: runtime?.qmpPort
                ?: VmRepository.DEFAULT_QMP_PORT
            val entry = onDisk {
                app.qmpTerminalController.executeCommand(
                    qmpPort = qmpPort,
                    rawCommand = rawCommand,
                    isVmRunningWithQemu = live
                )
            }
            _qmpHistory.update { history ->
                val existing = history[vmId].orEmpty()
                history + (vmId to (existing + entry).takeLast(QMP_HISTORY_LIMIT))
            }
        }
    }

    // --------------------------------------------------------- storage telemetry

    /** Recalculates VM directory, disk image, shared folder, modules folder, and snapshot stats. */
    fun refreshStorageStats(vmId: String) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val stats = onDisk {
                VmTelemetryMonitor.inspectVmStorage(
                    vmDir = app.vmRepository.vmDir(vmId),
                    diskImagePath = profile.diskImagePath,
                    snapshotCount = profile.snapshots.size
                )
            }
            _storageStats.update { it + (vmId to stats) }
        }
    }

    // ------------------------------------------------------------- transfer

    fun selectVm(vmId: String) {
        _state.update { it.copy(selectedVmId = vmId) }
        app.setActiveVm(vmId)
        io {
            reloadSelected()
        }
    }

    private suspend fun reloadSelected() {
        val vmId = _state.value.selectedVmId ?: return
        val profile = onDisk { app.vmRepository.get(vmId) } ?: return
        val transfer = app.transferManagerFor(vmId)
        val files = onDisk { runCatching { transfer.listFiles() }.getOrDefault(emptyList()) }
        val apks = onDisk { runCatching { transfer.apks() }.getOrDefault(emptyList()) }
        val commands = onDisk {
            runCatching { transfer.buildAdbInstallCommands(profile.adbForwardPort) }.getOrDefault(emptyList())
        }
        val modules = onDisk {
            runCatching { app.rootXposedConfiguratorFor(vmId).listModules() }.getOrDefault(emptyList())
        }
        val bootScript = onDisk {
            runCatching {
                app.rootXposedConfiguratorFor(vmId).buildBootScript(
                    profile.rootXposed,
                    profile.deviceSpoof,
                    profile.hardware,
                    profile.name
                )
            }.getOrDefault("")
        }
        val log = runCatching { app.vmInstanceManager.consoleLog(vmId) }.getOrDefault(emptyList())
        val nmeaLines = onDisk {
            runCatching { app.virtualGpsEngine.previewNmea(profile.virtualLocation) }
                .getOrDefault(emptyList())
        }
        val adbCommand = runCatching {
            app.virtualGpsEngine.adbGeoCommand(profile.virtualLocation, profile.adbForwardPort)
        }.getOrDefault("")
        _state.update {
            it.copy(
                selectedVmId = vmId,
                sharedFiles = files,
                apkFiles = apks,
                adbInstallCommands = commands,
                modules = modules,
                bootScriptPreview = bootScript,
                consoleLog = log,
                gpsNmeaLines = nmeaLines,
                gpsAdbCommand = adbCommand
            )
        }
    }

    fun importSharedFile(vmId: String, uri: Uri) {
        _state.update { it.copy(loading = true) }
        io {
            try {
                val name = displayName(uri)
                val target = onDisk {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("Unable to read selected file")
                    input.use { app.transferManagerFor(vmId).importFile(it, name) }
                }
                reloadSelected()
                toast("Imported to shared folder: ${target.name}")
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun pushApk(vmId: String, uri: Uri) {
        _state.update { it.copy(loading = true) }
        io {
            try {
                val name = displayName(uri)
                val staged = onDisk {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("Unable to read selected file")
                    input.use { app.transferManagerFor(vmId).stageApk(it, name) }
                }
                reloadSelected()
                toast("APK pushed: ${staged.name}")
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun deleteSharedFile(vmId: String, relativePath: String) {
        io {
            val deleted = onDisk { app.transferManagerFor(vmId).deleteFile(relativePath) }
            reloadSelected()
            toast(if (deleted) "Deleted $relativePath" else "Delete failed", isError = !deleted)
        }
    }

    fun exportSharedFile(vmId: String, relativePath: String, targetUri: Uri) {
        io {
            val transfer = app.transferManagerFor(vmId)
            onDisk {
                val output = app.contentResolver.openOutputStream(targetUri)
                    ?: error("Unable to write target file")
                output.use { transfer.exportFile(relativePath, it) }
            }
            toast("Exported $relativePath")
        }
    }

    fun stageModule(vmId: String, uri: Uri) {
        io {
            val name = displayName(uri)
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            val configurator = app.rootXposedConfiguratorFor(vmId)
            val staged = onDisk {
                val input = app.contentResolver.openInputStream(uri)
                    ?: error("Unable to read selected file")
                input.use { configurator.stageModule(it, name) }
            }
            val config = profile.rootXposed.copy(
                stagedModules = (profile.rootXposed.stagedModules + staged.name).distinct()
            )
            onDisk { app.vmRepository.update(profile.copy(rootXposed = config)) }
            regenerateBootFiles(profile.copy(rootXposed = config))
            refresh()
            reloadSelected()
            toast("Module added: ${staged.name}")
        }
    }

    fun removeModule(vmId: String, fileName: String) {
        io {
            val profile = onDisk { app.vmRepository.get(vmId) }
            if (profile == null) {
                toast("VM not found", isError = true)
                return@io
            }
            onDisk { app.rootXposedConfiguratorFor(vmId).removeModule(fileName) }
            val config = profile.rootXposed.copy(
                stagedModules = profile.rootXposed.stagedModules.filterNot { it == fileName }
            )
            onDisk { app.vmRepository.update(profile.copy(rootXposed = config)) }
            regenerateBootFiles(profile.copy(rootXposed = config))
            refresh()
            reloadSelected()
            toast("Module removed")
        }
    }

    fun refreshConsole(vmId: String) {
        val log = runCatching { app.vmInstanceManager.consoleLog(vmId) }.getOrDefault(emptyList())
        _state.update { it.copy(consoleLog = log) }
    }

    fun lastLaunchCommand(vmId: String): List<String> =
        runCatching { app.vmInstanceManager.lastLaunchCommand(vmId) }.getOrNull().orEmpty()

    fun overlaySettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${app.packageName}")
        )
}
