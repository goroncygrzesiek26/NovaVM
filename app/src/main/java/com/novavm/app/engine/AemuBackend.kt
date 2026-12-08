package com.novavm.app.engine

import com.novavm.app.data.VmBackendType
import com.novavm.app.data.VmProfile
import java.io.File

/**
 * Embedded AEmulator backend (`:aemu:app`).
 * Runs in-process via [AemuEngineAdapter] without requiring an external
 * `qemu-system-*` binary.
 */
class AemuBackend : VmBackend {

    override val backendName: String = "AEMU"
    override val backendType: VmBackendType = VmBackendType.AEMU

    override fun isSupported(capabilities: HostCapabilities): Boolean =
        capabilities.primaryAbi.contains("arm64", ignoreCase = true) ||
            capabilities.primaryAbi.contains("aarch64", ignoreCase = true)

    override fun buildLaunchCommand(
        profile: VmProfile,
        capabilities: HostCapabilities,
        sharedDir: File?,
        logDir: File?,
        binaryPath: String?
    ): List<String> = buildList {
        add("aemu-embedded")
        add("--image-id")
        add(profile.aemuImageId.ifBlank { "unassigned" })
        add("--width")
        add(profile.hardware.width.toString())
        add("--height")
        add(profile.hardware.height.toString())
        add("--dpi")
        add(profile.hardware.dpi.toString())
        if (sharedDir != null) {
            add("--shared-dir")
            add(sharedDir.absolutePath)
        }
    }
}
