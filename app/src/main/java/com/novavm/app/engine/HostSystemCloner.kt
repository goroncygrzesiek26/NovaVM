package com.novavm.app.engine

import android.content.Context
import android.os.Build
import android.os.Process
import app.aemu.core.Engine
import app.aemu.core.ImageStore
import app.aemu.core.TreeFixer
import app.aemu.core.VmPaths
import app.aemu.importer.Analyzer
import java.io.File
import java.io.IOException

/** Snapshot of the host Android device shown in Step 1 of Clone Host System. */
data class HostSystemInfo(
    val device: String,
    val codename: String,
    val systemVersion: String,
    val androidVersion: String,
    val buildId: String,
    val securityPatch: String,
    val supportedAbis: String,
    val defaultVmName: String
) {
    companion object {
        fun collect(): HostSystemInfo {
            val brand = (Build.MANUFACTURER ?: "Android").replaceFirstChar { it.uppercase() }
            val model = Build.MODEL ?: "Device"
            val device = if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model"
            val codename = Build.DEVICE ?: "generic"
            val sdk = Build.VERSION.SDK_INT
            val rel = Build.VERSION.RELEASE ?: "15"
            val patch = if (sdk >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH ?: "Unknown" else "Unknown"
            val display = (Build.DISPLAY ?: "").ifBlank { Build.ID ?: "Unknown" }
            val sysVer = readSystemProp("ro.build.version.oplusrom")
                .ifBlank { readSystemProp("ro.miui.ui.version.name") }
                .ifBlank { readSystemProp("ro.build.version.incremental") }
                .ifBlank { "Android $rel" }
            val abis = (Build.SUPPORTED_ABIS ?: emptyArray()).joinToString(", ")
            return HostSystemInfo(
                device = device,
                codename = codename,
                systemVersion = sysVer,
                androidVersion = "$rel (API $sdk)",
                buildId = display,
                securityPatch = patch,
                supportedAbis = abis,
                defaultVmName = "$device · Android $rel"
            )
        }

        private fun readSystemProp(key: String): String = runCatching {
            val p = ProcessBuilder("getprop", key).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor()
            out
        }.getOrDefault("")
    }
}

/** A host system partition candidate that can be cloned into an AEMU rootfs image. */
data class HostPartitionItem(
    val name: String,
    val mountPath: String,
    val sizeBytes: Long,
    val required: Boolean,
    val preselected: Boolean,
    val description: String
)

/**
 * Clones the rooted host Android device's read-only system partitions (`/system`, `/system_ext`,
 * `/product`, `/vendor`, `/odm`, OEM `my_*` / `mi_ext` partitions) into a standalone AEMU guest
 * image and runs AEMU's [Analyzer] + [TreeFixer] so it boots as an independent virtual machine.
 */
class HostSystemCloner(private val ctx: Context) {

    @Volatile
    var cancelled: Boolean = false

    @Volatile
    private var activeProcess: java.lang.Process? = null

    fun cancel() {
        cancelled = true
        runCatching { activeProcess?.destroyForcibly() }
    }

    /** Returns true if `su -c id` succeeds with `uid=0`. */
    fun checkRootAccess(): Boolean = runCatching {
        val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        code == 0 && out.contains("uid=0")
    }.getOrDefault(false)

    /**
     * Scans mounted system/OEM partitions on the host via `su` and measures their sizes.
     * Uses `du -skx` (stay on filesystem) so sub-mounts like `/vendor/firmware_mnt` or `/data`
     * are never double-counted.
     */
    fun scanPartitions(): List<HostPartitionItem> {
        val script = """
            for p in /system /system_ext /product /vendor /odm /my_stock /my_product /my_bigball /my_heytap /my_region /my_carrier /my_engineering /my_manifest /my_preload /my_company /my_reserve /mi_ext /prism /optics /vgc /apex; do
              if [ -d "${'$'}p" ] && [ ! -L "${'$'}p" ]; then
                kb=${'$'}(du -skx "${'$'}p" 2>/dev/null | awk 'NR==1{print ${'$'}1}')
                if [ -n "${'$'}kb" ] && [ "${'$'}kb" -ge 64 ]; then
                  echo "${'$'}p|${'$'}kb"
                fi
              fi
            done
        """.trimIndent()

        val raw = runSuCapture(script) ?: return emptyList()
        val items = ArrayList<HostPartitionItem>()
        for (line in raw.lineSequence()) {
            val parts = line.trim().split('|')
            if (parts.size != 2) continue
            val path = parts[0].trim()
            val kb = parts[1].trim().toLongOrNull() ?: continue
            val name = path.removePrefix("/")
            val (required, preselected, desc) = classifyPartition(name)
            items += HostPartitionItem(
                name = name,
                mountPath = path,
                sizeBytes = kb * 1024L,
                required = required,
                preselected = preselected,
                description = desc
            )
        }
        return items
    }

    private fun classifyPartition(name: String): Triple<Boolean, Boolean, String> = when {
        name == "system" -> Triple(true, true, "Required to start Android (framework, bins, libs)")
        name == "system_ext" -> Triple(false, true, "Extended system framework & priv-apps · Preselected")
        name == "product" -> Triple(false, true, "Product overlays, apps & framework · Preselected")
        name == "vendor" -> Triple(false, true, "System config & HAL libs (hardware blobs skipped) · Preselected")
        name == "odm" -> Triple(false, true, "Device manufacturer overlays & props · Preselected")
        name in setOf("my_stock", "my_product", "my_bigball", "my_heytap", "my_manifest", "my_region", "mi_ext", "prism", "optics") ->
            Triple(false, true, "OEM partition mounted at /$name · Preselected")
        name == "apex" -> Triple(false, false, "Flattened active APEX modules (optional; /system/apex is already included)")
        else -> Triple(false, false, "Optional OEM partition mounted at /$name")
    }

    /**
     * Clones [selectedPartitions] from the rooted host into a new AEMU image and analyzes it.
     */
    fun cloneHostSystem(
        imageName: String,
        selectedPartitions: List<HostPartitionItem>,
        importVendorServices: Boolean,
        onProgress: (stage: String, progress: Float) -> Unit,
        onLog: (String) -> Unit = {}
    ): AemuImageSummary {
        cancelled = false
        if (!checkRootAccess()) {
            throw IOException("Root (su) access is required to clone host system partitions")
        }
        val partitions = selectedPartitions.ifEmpty {
            throw IOException("Select at least the system partition to clone")
        }
        if (partitions.none { it.name == "system" }) {
            throw IOException("The system partition is required")
        }

        val id = ImageStore.newId(ctx)
        val paths = VmPaths(ctx, id)
        val root = paths.root
        root.mkdirs()

        val uid = Process.myUid()
        val totalSteps = partitions.size + 3 // partitions + rootfiles + chown + analyze

        try {
            onProgress("Preparing rootfs skeleton…", 0.02f)
            // Create standard Android root mountpoints and copy top-level init*.rc / props.
            val prepScript = """
                ROOT="${root.absolutePath}"
                mkdir -p "${'$'}ROOT/data" "${'$'}ROOT/cache" "${'$'}ROOT/dev" "${'$'}ROOT/proc" "${'$'}ROOT/sys" "${'$'}ROOT/mnt" "${'$'}ROOT/storage" "${'$'}ROOT/sdcard" "${'$'}ROOT/apex"
                for f in /init*.rc /default.prop /plat_property_contexts /system_ext_property_contexts /product_property_contexts /vendor_property_contexts; do
                  if [ -f "${'$'}f" ] && [ ! -L "${'$'}f" ]; then
                    cp -a "${'$'}f" "${'$'}ROOT/" 2>/dev/null || true
                  fi
                done
            """.trimIndent()
            runSuChecked(prepScript, "prepare skeleton")

            partitions.forEachIndexed { idx, part ->
                if (cancelled) throw IOException("Clone cancelled")
                val frac = (idx + 1).toFloat() / totalSteps.toFloat() * 0.85f
                onProgress("Cloning /${part.name} (${idx + 1}/${partitions.size})…", frac)
                onLog("cloning ${part.mountPath} -> ${root.absolutePath}/${part.name}")

                val copyScript = if (part.name == "vendor") {
                    // Copy /vendor while skipping hardware-only sub-mounts (modem/DSP/BT firmware).
                    """
                    SRC="${part.mountPath}"
                    DST="${root.absolutePath}/vendor"
                    mkdir -p "${'$'}DST"
                    for entry in "${'$'}SRC"/* "${'$'}SRC"/.[!.]*; do
                      [ -e "${'$'}entry" ] || [ -L "${'$'}entry" ] || continue
                      base=${'$'}(basename "${'$'}entry")
                      case "${'$'}base" in
                        firmware_mnt|dsp|bt_firmware|radio|modem|rfs) continue ;;
                      esac
                      cp -a "${'$'}entry" "${'$'}DST/" 2>/dev/null || true
                    done
                    ${if (!importVendorServices) """rm -f "${'$'}DST"/etc/init/*.rc 2>/dev/null || true""" else ""}
                    """.trimIndent()
                } else {
                    """
                    SRC="${part.mountPath}"
                    DST="${root.absolutePath}/${part.name}"
                    mkdir -p "${'$'}DST"
                    cp -a "${'$'}SRC"/. "${'$'}DST/" 2>/dev/null || true
                    """.trimIndent()
                }
                runSuChecked(copyScript, "clone /${part.name}")
            }

            if (cancelled) throw IOException("Clone cancelled")
            onProgress("Fixing permissions for NovaVM sandbox…", 0.88f)
            val chownScript = """
                DIR="${paths.dir.absolutePath}"
                chown -R $uid:$uid "${'$'}DIR"
                chmod -R u+rwX "${'$'}DIR" 2>/dev/null || true
            """.trimIndent()
            runSuChecked(chownScript, "fix ownership")

            val sysFramework = File(root, "system/framework")
            val sysBuildProp = File(root, "system/build.prop")
            if (!sysFramework.isDirectory && !sysBuildProp.isFile) {
                throw IOException("Cloned /system is empty (missing system/framework and system/build.prop)")
            }

            if (cancelled) throw IOException("Clone cancelled")
            onProgress("Analyzing cloned Android firmware…", 0.94f)
            val analyzed = Analyzer(ctx, paths, null).analyze(id, imageName.ifBlank { "Host Clone" })
            TreeFixer(ctx, paths, analyzed, onLog).sanitize()

            val isArm64 = analyzed.abi.contains("arm64", ignoreCase = true) ||
                analyzed.abi.contains("aarch64", ignoreCase = true)
            val finalImg = analyzed.copy(
                name = imageName.ifBlank { analyzed.name },
                engine = if (isArm64 && analyzed.engine == Engine.KK) Engine.N64 else analyzed.engine,
                settings = analyzed.settings.copy(
                    disableWatchdog = analyzed.api >= 34,
                    useArtBootImage = analyzed.api >= 34
                ),
                sizeBytes = ImageStore.du(paths.dir)
            )
            ImageStore.save(ctx, finalImg)
            onProgress("Host system clone ready", 1f)
            return AemuImageSummary(
                id = finalImg.id,
                name = finalImg.name,
                release = finalImg.release,
                api = finalImg.api,
                abi = finalImg.abi,
                engine = finalImg.engine.name,
                sizeBytes = finalImg.sizeBytes,
                createdAt = finalImg.createdAt
            )
        } catch (t: Throwable) {
            runCatching {
                runSuCapture("rm -rf \"${paths.dir.absolutePath}\"")
            }
            throw t
        }
    }

    private fun runSuCapture(script: String): String? = runCatching {
        val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        activeProcess = p
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        if (activeProcess === p) activeProcess = null
        out
    }.getOrNull()

    private fun runSuChecked(script: String, step: String) {
        val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        activeProcess = p
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (activeProcess === p) activeProcess = null
        if (cancelled) throw IOException("Clone cancelled")
        if (code != 0) {
            throw IOException("Failed to $step (exit $code): ${out.take(240)}")
        }
    }
}
