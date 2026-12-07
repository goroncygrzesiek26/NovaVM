package com.novavm.app.overlay

import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmProfile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Built-in Android shell interpreter for the NovaVM virtual desktop.
 *
 * Design constraints:
 * 1. Pure Kotlin / JVM with **no Android framework dependencies**, so it can run directly in
 *    `src/test` JUnit tests (see `VirtualShellInterpreterTest`).
 * 2. All output is derived from [VmProfile]: device model, fingerprint, RAM, battery, virtual
 *    GPS, etc., keeping the virtual terminal consistent with the VM configuration on the host.
 * 3. Only `ls` touches the real filesystem, strictly limited to the caller-supplied [File]
 *    shared directory (mapped to `/mnt/novavm_share` inside the guest).
 */
object VirtualShellInterpreter {

    /** Sentinel value signaling the terminal to clear its buffer instead of printing it. */
    const val CLEAR_SENTINEL: String = "__CLEAR__"

    /** Mount path of the shared folder inside the guest. */
    const val SHARE_MOUNT_PATH: String = "/mnt/novavm_share"

    private const val KERNEL_RELEASE_ARM64 = "5.15.104-android14-11-g4c1d8a2f9b07"
    private const val KERNEL_RELEASE_X86_64 = "6.1.25-android14-11-g9d2a7f41c6e8"
    private const val ANDROID_RELEASE = "14"
    private const val ANDROID_SDK = "34"

    private const val ROOT_ID_LINE: String =
        "uid=0(root) gid=0(root) groups=0(root) context=u:r:magisk:s0"

    private const val SHELL_ID_LINE: String =
        "uid=2000(shell) gid=2000(shell) groups=2000(shell),1004(input),1007(log)," +
            "1011(adb),1015(sdcard_rw),1028(sdcard_r),3001(net_bt_admin),3002(net_bt)," +
            "3003(inet),3006(net_bw_stats),3009(readproc),3011(uhid) context=u:r:shell:s0"

    private val WHITESPACE = Regex("\\s+")

    /**
     * Executes a single guest command and returns the terminal text output.
     *
     * @param command Full command line entered by the user; leading/trailing whitespace allowed.
     * @param profile Active VM profile supplying identity and hardware metadata.
     * @param sharedDir Real host shared folder; null if not mounted.
     * @return Text to display; [CLEAR_SENTINEL] to clear screen; empty string for blank input.
     */
    fun execute(command: String, profile: VmProfile, sharedDir: File? = null): String {
        val raw = command.trim()
        if (raw.isEmpty()) return ""
        val tokens = raw.split(WHITESPACE)
        val name = tokens.first()
        val args = tokens.drop(1)
        return when (name) {
            "help", "--help", "-h" -> helpText()
            "uname" -> uname(args, profile)
            "id", "whoami" -> idLine(profile)
            "getprop" -> getprop(args, profile)
            "ls", "ll", "dir" -> listShared(rawName = name, args = args, sharedDir = sharedDir)
            "gps", "location" -> gpsStatus(profile)
            "free" -> freeStatus(args, profile)
            "battery" -> batteryStatus(profile)
            "dumpsys" -> if (args.firstOrNull() == "battery") {
                batteryStatus(profile)
            } else {
                notFound(name)
            }
            "clear", "cls" -> CLEAR_SENTINEL
            "pwd" -> SHARE_MOUNT_PATH
            "date" -> dateLine()
            "uptime" -> uptimeLine(profile)
            "df" -> diskUsage(args, profile)
            "ps" -> processList(profile)
            "echo" -> args.joinToString(" ")
            "wm" -> windowSize(args, profile)
            "su" -> suResult(profile)
            "exit", "logout" -> "Session ended. Tap the back button in the top-left corner to return to the virtual desktop."
            else -> notFound(name)
        }
    }

    // region Built-in Command Implementations

    private fun helpText(): String = buildString {
        appendLine("NovaVM Virtual Android Shell (Built-in Commands)")
        appendLine("  help           Show this help message")
        appendLine("  uname [-a]     Print kernel info (architecture from VM profile)")
        appendLine("  id / whoami    Print current user identity")
        appendLine("  getprop [key]  Print system properties (all if no key given)")
        appendLine("  ls [-l] [path] List files in $SHARE_MOUNT_PATH shared folder")
        appendLine("  gps            Print current virtual GPS status")
        appendLine("  free [-m]      Print VM memory usage (based on configured RAM)")
        appendLine("  battery        Print virtual battery status")
        appendLine("  clear          Clear terminal output")
        append("Note: This shell runs in the NovaVM virtual desktop layer and does not modify your host device.")
    }

    private fun uname(args: List<String>, profile: VmProfile): String {
        val machine = machineOf(profile.architecture)
        val release = releaseOf(profile.architecture)
        val flags = args.firstOrNull { it.startsWith("-") }?.drop(1).orEmpty()
        if (args.none { it.startsWith("-") }) return "Linux"
        if (flags.isEmpty() || 'a' in flags || "all" in args) {
            return "Linux localhost $release #1 SMP PREEMPT Tue Feb 6 09:42:11 UTC 2024 " +
                "$machine Toybox"
        }
        val parts = mutableListOf<String>()
        if ('s' in flags) parts += "Linux"
        if ('n' in flags) parts += "localhost"
        if ('r' in flags) parts += release
        if ('v' in flags) parts += "#1 SMP PREEMPT Tue Feb 6 09:42:11 UTC 2024"
        if ('m' in flags) parts += machine
        if ('o' in flags) parts += "Toybox"
        return if (parts.isEmpty()) "Linux" else parts.joinToString(" ")
    }

    /**
     * `id` and `whoami` share the same identity output: `uid=0(root)` when Root is enabled,
     * otherwise `uid=2000(shell)` (matching `su` availability).
     */
    private fun idLine(profile: VmProfile): String =
        if (profile.rootXposed.rootEnabled) ROOT_ID_LINE else SHELL_ID_LINE

    private fun getprop(args: List<String>, profile: VmProfile): String {
        val props = properties(profile)
        val key = args.firstOrNull()?.trim()
        if (key.isNullOrEmpty()) {
            return props.entries.joinToString("\n") { "[${it.key}]: [${it.value}]" }
        }
        // Real getprop prints an empty line for unknown keys; keep the same behavior.
        return props[key] ?: ""
    }

    private fun properties(profile: VmProfile): LinkedHashMap<String, String> {
        val spoof = profile.deviceSpoof
        val loc = profile.virtualLocation
        val identity = profile.extendedIdentity
        val incremental = spoof.buildFingerprint.substringAfterLast('/').substringBefore(':')
        val map = LinkedHashMap<String, String>(40)
        map["ro.product.model"] = spoof.model
        map["ro.product.brand"] = spoof.brand
        map["ro.product.manufacturer"] = spoof.manufacturer
        map["ro.product.device"] = spoof.device
        map["ro.product.board"] = spoof.board
        map["ro.product.name"] = if (spoof.device.isBlank()) spoof.brand else spoof.device
        map["ro.product.cpu.abi"] = profile.architecture.abiLabel
        map["ro.product.cpu.abilist"] = if (profile.architecture == VmArchitecture.ARM64) {
            "arm64-v8a,armeabi-v7a,armeabi"
        } else {
            "x86_64,x86"
        }
        map["ro.build.fingerprint"] = spoof.buildFingerprint
        map["ro.build.version.release"] = ANDROID_RELEASE
        map["ro.build.version.sdk"] = ANDROID_SDK
        map["ro.build.version.incremental"] = if (incremental.isBlank()) "0" else incremental
        map["ro.build.version.security_patch"] = "2024-02-05"
        map["ro.build.type"] = "user"
        map["ro.build.tags"] = "release-keys"
        map["ro.build.date.utc"] = "1707212531"
        map["ro.serialno"] = identity.serialNumber.ifBlank { "unknown" }
        map["ro.hardware"] = if (profile.architecture == VmArchitecture.ARM64) "qcom" else "ranchu"
        map["ro.boot.qemu"] = "1"
        map["ro.debuggable"] = if (profile.rootXposed.rootEnabled) "1" else "0"
        map["ro.secure"] = if (profile.rootXposed.rootEnabled) "0" else "1"
        map["gsm.operator.alpha"] = identity.carrierName.ifBlank { "NovA VM" }
        map["gsm.sim.operator.alpha"] = identity.carrierName.ifBlank { "NovA VM" }
        map["gsm.operator.numeric"] = identity.mccMnc
        map["net.hostname"] = "novavm-" + spoof.device.ifBlank { "guest" }
        map["persist.sys.timezone"] = "Asia/Shanghai"
        map["persist.novavm.root"] = if (profile.rootXposed.rootEnabled) "1" else "0"
        map["persist.novavm.xposed"] = if (profile.rootXposed.xposedEnabled) "1" else "0"
        map["persist.novavm.gms"] = if (profile.gms.enabled) "1" else "0"
        map["persist.novavm.arch"] = profile.architecture.name
        map["persist.novavm.ram_mb"] = profile.hardware.ramMb.toString()
        map["persist.novavm.imei"] = spoof.imei
        map["persist.novavm.android_id"] = spoof.androidId
        map["persist.novavm.gps.enabled"] = if (loc.enabled) "1" else "0"
        map["persist.novavm.gps.city"] = loc.presetName
        map["persist.novavm.gps.lat"] = decimal(loc.latitude, 6)
        map["persist.novavm.gps.lon"] = decimal(loc.longitude, 6)
        map["persist.novavm.gps.alt"] = decimal(loc.altitude, 1)
        map["persist.novavm.gps.mode"] = loc.mode.name
        return map
    }

    private fun listShared(rawName: String, args: List<String>, sharedDir: File?): String {
        val longFormat = rawName == "ll" || args.any { it.startsWith("-") && 'l' in it }
        val requested = args.firstOrNull { !it.startsWith("-") }
        val target: File? = when {
            requested == null -> sharedDir
            requested.trimEnd('/') == SHARE_MOUNT_PATH -> sharedDir
            else -> null
        }
        if (target == null) {
            return if (requested == null) {
                "ls: $SHARE_MOUNT_PATH: Shared folder not mounted (import files via Host File Transfer first)"
            } else {
                "ls: $requested: No such file or directory"
            }
        }
        if (!target.exists()) {
            return "ls: $SHARE_MOUNT_PATH: Shared folder unavailable ($SHARE_MOUNT_PATH)"
        }
        if (target.isFile) {
            return if (longFormat) longLine(target) else target.name
        }
        val entries = target.listFiles()
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            .orEmpty()
        if (entries.isEmpty()) return ""
        return if (longFormat) {
            entries.joinToString("\n") { longLine(it) }
        } else {
            entries.joinToString("\n") { it.name }
        }
    }

    private fun longLine(file: File): String {
        val permissions = if (file.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
        val size = if (file.isDirectory) 4096L else file.length()
        return "$permissions root root " + String.format(Locale.US, "%10d", size) + " " + file.name
    }

    private fun gpsStatus(profile: VmProfile): String {
        val loc = profile.virtualLocation
        return buildString {
            appendLine("Virtual GPS: ${if (loc.enabled) "Enabled" else "Disabled"}")
            appendLine("City: ${loc.presetName.ifBlank { "Unnamed point" }}")
            appendLine("Latitude: ${decimal(loc.latitude, 6)}")
            appendLine("Longitude: ${decimal(loc.longitude, 6)}")
            appendLine("Altitude: ${decimal(loc.altitude, 1)} m")
            appendLine("Speed: ${decimal(loc.speedMps.toDouble(), 2)} m/s")
            appendLine("Bearing: ${decimal(loc.bearingDegrees.toDouble(), 1)}°")
            appendLine("Accuracy: ±${decimal(loc.accuracyMeters.toDouble(), 1)} m")
            appendLine("Mode: ${locationModeLabel(loc.mode)}")
            append("Jitter: ${if (loc.jitterEnabled) "On" else "Off"}")
        }
    }

    private fun freeStatus(args: List<String>, profile: VmProfile): String {
        val inMegabytes = args.any { it == "-m" || it == "-M" || it == "--mega" }
        val multiplier = if (inMegabytes) 1L else 1024L
        val total = profile.hardware.ramMb.toLong() * multiplier
        val buffers = total * 3 / 100
        val cached = total * 11 / 100
        val used = total * 46 / 100
        val shared = total * 2 / 100
        val freeMem = (total - used - buffers - cached).coerceAtLeast(0)
        val header = "             total         used         free       shared      buffers"
        val mem = "Mem:     " + cell(total) + cell(used) + cell(freeMem) + cell(shared) + cell(buffers)
        val cacheLine =
            "-/+ buffers/cache: " + cell(used - buffers - cached) + cell(freeMem + buffers + cached)
        val swap = "Swap:    " + cell(0L) + cell(0L) + cell(0L)
        return listOf(header, mem, cacheLine, swap).joinToString("\n")
    }

    private fun batteryStatus(profile: VmProfile): String {
        val sensors = profile.sensors
        val override = sensors.batteryOverrideEnabled
        val level = if (override) sensors.batteryLevel.coerceIn(0, 100) else 100
        val charging = override && sensors.batteryCharging
        val voltage = 3.70 + level * 0.005
        return buildString {
            appendLine("Level: $level%")
            appendLine("Status: ${if (charging) "Charging" else "Not charging"}")
            appendLine("Temperature: ${decimal(sensors.batteryTempC.toDouble(), 1)}°C")
            appendLine("Voltage: ${decimal(voltage, 2)} V")
            appendLine("Health: Good")
            appendLine("Technology: Li-ion")
            append("Override: ${if (override) "Virtual battery enabled" else "Disabled (default full charge)"}")
        }
    }

    private fun dateLine(): String {
        val formatter = SimpleDateFormat("EEE MMM d HH:mm:ss z yyyy", Locale.US)
        return formatter.format(Date())
    }

    private fun uptimeLine(profile: VmProfile): String {
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
        val cores = profile.hardware.cpuCores
        return " ${formatter.format(Date())} up 3:12, 0 users, load average: " +
            "${decimal(0.31 + cores * 0.02, 2)}, ${decimal(0.24 + cores * 0.01, 2)}, 0.18"
    }

    private fun diskUsage(args: List<String>, profile: VmProfile): String {
        val human = args.any { it == "-h" }
        val totalKb = profile.hardware.diskSizeGb.toLong() * 1024L * 1024L
        val systemKb = totalKb / 8
        val dataKb = totalKb - systemKb
        val dataUsed = dataKb * 38 / 100
        val systemUsed = systemKb * 71 / 100
        return if (human) {
            listOf(
                "Filesystem       Size  Used Avail Use% Mounted on",
                "tmpfs           " + sizeGb(systemKb) + " " + sizeGb(systemUsed) + " " +
                    sizeGb(systemKb - systemUsed) + "  71% /system",
                "/dev/block/dm-4 " + sizeGb(dataKb) + " " + sizeGb(dataUsed) + " " +
                    sizeGb(dataKb - dataUsed) + "  38% /data",
                "sdcardfs        " + sizeGb(dataKb) + " " + sizeGb(dataUsed) + " " +
                    sizeGb(dataKb - dataUsed) + "  38% /storage/emulated"
            ).joinToString("\n")
        } else {
            listOf(
                "Filesystem       1K-blocks        Used   Available Use% Mounted on",
                "tmpfs            " + cell(systemKb) + cell(systemUsed) +
                    cell(systemKb - systemUsed) + cell(71L) + " /system",
                "/dev/block/dm-4   " + cell(dataKb) + cell(dataUsed) +
                    cell(dataKb - dataUsed) + cell(38L) + " /data",
                "sdcardfs         " + cell(dataKb) + cell(dataUsed) +
                    cell(dataKb - dataUsed) + cell(38L) + " /storage/emulated"
            ).joinToString("\n")
        }
    }

    private fun processList(profile: VmProfile): String {
        val binary = if (profile.architecture == VmArchitecture.ARM64) "aarch64" else "x86_64"
        val rows = mutableListOf(
            "USER      PID   PPID  TIME     NAME",
            "root        1      0  0:00:12 init",
            "root      312      1  0:00:04 zygote64",
            "system    845    312  0:01:37 system_server"
        )
        if (profile.gms.enabled) {
            rows += "u0_a34   1512    845  0:00:41 com.google.android.gms.persistent"
        }
        rows += "u0_a12   1930    845  0:00:26 com.android.systemui"
        rows += "shell    2411   1930  0:00:03 ${profile.displayName}-shell"
        rows += "root     ${2480 + profile.hardware.cpuCores}      1  0:00:09 qemu-system-$binary"
        return rows.joinToString("\n")
    }

    private fun windowSize(args: List<String>, profile: VmProfile): String {
        val hardware = profile.hardware
        return when (args.firstOrNull()) {
            "size" -> "Physical size: ${hardware.width}x${hardware.height}"
            "density" -> "Physical density: ${hardware.dpi}"
            else -> "Usage: wm size | wm density"
        }
    }

    private fun suResult(profile: VmProfile): String =
        if (profile.rootXposed.rootEnabled) {
            val magiskMode = if (profile.rootXposed.magiskHideEnabled) "Hidden" else "Normal"
            "su: Switched to root (NovaVM virtual root, Magisk mode=$magiskMode)"
        } else {
            "su: Permission denied (Root is disabled for this VM; enable it in Settings -> Root)"
        }

    private fun notFound(name: String): String =
        "sh: $name: command not found (type help to list available commands)"

    // endregion

    // region Formatting Helpers

    private fun machineOf(architecture: VmArchitecture): String = when (architecture) {
        VmArchitecture.ARM64 -> "aarch64"
        VmArchitecture.X86_64 -> "x86_64"
    }

    private fun releaseOf(architecture: VmArchitecture): String = when (architecture) {
        VmArchitecture.ARM64 -> KERNEL_RELEASE_ARM64
        VmArchitecture.X86_64 -> KERNEL_RELEASE_X86_64
    }

    private fun locationModeLabel(mode: VirtualLocationMode): String = when (mode) {
        VirtualLocationMode.STATIC -> "Static (STATIC)"
        VirtualLocationMode.ROUTE_WALK -> "Route Walk (ROUTE_WALK)"
        VirtualLocationMode.JOYSTICK -> "Joystick (JOYSTICK)"
    }

    private fun decimal(value: Double, digits: Int): String =
        String.format(Locale.US, "%.${digits}f", value)

    private fun cell(value: Long): String = String.format(Locale.US, "%13d", value)

    private fun sizeGb(kilobytes: Long): String {
        val megabytes = kilobytes / 1024.0
        return if (megabytes >= 1024.0) {
            String.format(Locale.US, "%.1fG", megabytes / 1024.0)
        } else {
            String.format(Locale.US, "%.0fM", megabytes)
        }
    }

    // endregion
}
