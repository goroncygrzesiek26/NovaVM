package com.novavm.app

import android.app.Application
import android.content.Context
import com.novavm.app.data.DevicePresets
import com.novavm.app.data.DeviceSpoofGenerator
import com.novavm.app.data.RomDownloader
import com.novavm.app.data.RomRepository
import com.novavm.app.data.RootXposedConfig
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmBackendType
import com.novavm.app.data.VmHardwareConfig
import com.novavm.app.data.VmProfile
import com.novavm.app.data.VmRepository
import com.novavm.app.engine.AemuEngineAdapter
import com.novavm.app.engine.HostCapabilities
import com.novavm.app.engine.QmpTerminalController
import com.novavm.app.engine.RuntimeSetupManager
import com.novavm.app.engine.VmInstanceManager
import com.novavm.app.location.RouteSimulator
import com.novavm.app.location.VirtualGpsEngine
import com.novavm.app.root.RootXposedConfigurator
import com.novavm.app.transfer.HostGuestTransferManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide dependency container for NovaVM.
 *
 * The repositories are plain, Android-free classes (see Batch 1): the app only
 * supplies their private sandbox directory. Per-VM collaborators
 * ([HostGuestTransferManager], [RootXposedConfigurator]) are cached by VM id and
 * additionally exposed for the "active" VM so services and activities that do
 * not care about ids can grab them directly.
 */
class NovaVmApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Extract bundled QEMU shared libraries (runtime/lib) and BIOS files (runtime/share/qemu)
        // in the background so downloaded Termux QEMU binaries can link immediately.
        Thread(
            {
                runCatching {
                    runtimeSetupManager.installBundledLibsIfNeeded {
                        runCatching { assets.open("qemu-runtime-libs.zip") }.getOrNull()
                    }
                }
            },
            "novavm-lib-extract"
        ).apply { isDaemon = true }.start()
    }

    val storageRoot: File get() = File(filesDir, "novavm")

    val hostCapabilities: HostCapabilities by lazy {
        runCatching { HostCapabilities.detect() }.getOrElse { HostCapabilities.conservative() }
    }

    val vmRepository: VmRepository by lazy { VmRepository(storageRoot) }

    val romRepository: RomRepository by lazy { RomRepository(storageRoot) }

    /**
     * Installation and import manager for QEMU runtime components
     * (`runtime/bin` + `runtime/firmware`).
     *
     * Rooted in the app's private files directory:
     * `[rootDir]/runtime/bin/qemu-system-aarch64` and
     * `[rootDir]/runtime/firmware/edk2-aarch64-code.fd`. The imported absolute
     * path is used directly by [VmInstanceManager] as the first launch argument.
     */
    val runtimeSetupManager: RuntimeSetupManager by lazy { RuntimeSetupManager(filesDir) }

    /** Open-source ROM catalog downloader with resume, progress updates, and auto-registration. */
    val romDownloader: RomDownloader by lazy { RomDownloader() }

    /**
     * QMP / HMP console bridge.
     *
     * [QmpTerminalController] is a stateless singleton; this property provides a
     * single entry point so ViewModels and UI screens do not hold separate references.
     */
    val qmpTerminalController: QmpTerminalController get() = QmpTerminalController

    /** Mock GPS renderer shared by the ViewModel, the display HUD and tests. */
    val virtualGpsEngine: VirtualGpsEngine by lazy { VirtualGpsEngine() }

    /** Embedded AEmulator (`:aemu:app`) lifecycle, import, display, input & logcat adapter. */
    val aemuEngineAdapter: AemuEngineAdapter by lazy { AemuEngineAdapter(this) }

    val vmInstanceManager: VmInstanceManager by lazy {
        VmInstanceManager(
            repository = vmRepository,
            capabilitiesProvider = { hostCapabilities },
            virtualGps = virtualGpsEngine,
            runtimeSetup = runtimeSetupManager,
            aemuAdapter = aemuEngineAdapter
        ).also { manager ->
            runCatching { manager.refresh() }
        }
    }

    /**
     * Route movement simulator shared by every screen, so playback keeps
     * running while the user moves between the detail tab, the fullscreen
     * display and the floating window.
     */
    val routeSimulator: RouteSimulator by lazy {
        RouteSimulator(repository = vmRepository, instanceManager = vmInstanceManager)
    }

    private val transferManagers = ConcurrentHashMap<String, HostGuestTransferManager>()
    private val rootConfigurators = ConcurrentHashMap<String, RootXposedConfigurator>()

    @Volatile
    private var activeVmId: String? = null

    /** Manager bound to the most recently opened VM (or the first profile). */
    val transferManager: HostGuestTransferManager
        get() = transferManagerFor(resolveActiveVmId())

    /** Configurator bound to the most recently opened VM (or the first profile). */
    val rootXposedConfigurator: RootXposedConfigurator
        get() = rootXposedConfiguratorFor(resolveActiveVmId())

    fun transferManagerFor(vmId: String): HostGuestTransferManager =
        transferManagers.getOrPut(vmId) { HostGuestTransferManager(vmRepository, vmId) }

    fun rootXposedConfiguratorFor(vmId: String): RootXposedConfigurator =
        rootConfigurators.getOrPut(vmId) { RootXposedConfigurator(vmRepository, vmId) }

    fun setActiveVm(vmId: String?) {
        activeVmId = vmId
    }

    private fun resolveActiveVmId(): String =
        activeVmId
            ?: vmRepository.loadAll().firstOrNull()?.id
            ?: FALLBACK_VM_ID

    /** One-tap default profile used by the empty state on the instances tab. */
    fun createDefaultVm(name: String = "NovaVM Pixel"): VmProfile {
        val capabilities = hostCapabilities
        val architecture =
            if (capabilities.primaryAbi.equals("x86_64", ignoreCase = true)) {
                VmArchitecture.X86_64
            } else {
                VmArchitecture.ARM64
            }
        val hardware = VmHardwareConfig(
            cpuCores = capabilities.cpuCores.coerceIn(1, 8).coerceAtLeast(2),
            ramMb = capabilities.recommendedRamMb.coerceIn(1024, 8192),
            diskSizeGb = 16,
            width = 720,
            height = 1280,
            dpi = 320,
            targetFps = 60
        )
        val created = vmInstanceManager.createProfile(
            name = name,
            architecture = architecture,
            backendType = if (capabilities.avfUsable) VmBackendType.AVF else VmBackendType.AUTO,
            hardware = hardware,
            deviceSpoof = DeviceSpoofGenerator.forPreset(DevicePresets.pixel8Pro),
            rootXposed = RootXposedConfig(rootEnabled = true)
        )
        setActiveVm(created.id)
        return created
    }

    companion object {
        private const val FALLBACK_VM_ID = "novavm-preview"

        fun from(context: Context): NovaVmApp =
            context.applicationContext as NovaVmApp
    }
}
