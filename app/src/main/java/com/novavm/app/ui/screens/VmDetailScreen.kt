package com.novavm.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novavm.app.data.BackgroundKeepAliveConfig
import com.novavm.app.data.DevicePresets
import com.novavm.app.data.DeviceSpoofConfig
import com.novavm.app.data.DeviceSpoofGenerator
import com.novavm.app.data.ForwardProtocol
import com.novavm.app.data.GeoPoint
import com.novavm.app.data.GmsConfig
import com.novavm.app.data.GpuMode
import com.novavm.app.data.LocationPresets
import com.novavm.app.data.PortForwardPresets
import com.novavm.app.data.PortForwardRule
import com.novavm.app.data.RootXposedConfig
import com.novavm.app.data.RouteLoopMode
import com.novavm.app.data.VirtualLocationConfig
import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VirtualSensorConfig
import com.novavm.app.data.VmHardwareConfig
import com.novavm.app.data.VmProfile
import com.novavm.app.data.VmStatus
import com.novavm.app.engine.QmpConsoleEntry
import com.novavm.app.engine.QmpTerminalController
import com.novavm.app.engine.VmStorageStats
import com.novavm.app.engine.VmTelemetryMonitor
import com.novavm.app.location.GeoMath
import com.novavm.app.location.MapTileSource
import com.novavm.app.location.RoutePlaybackState
import com.novavm.app.location.RouteSimulator
import com.novavm.app.overlay.KeepAliveService
import com.novavm.app.ui.NovaUiState
import com.novavm.app.ui.NovaVmViewModel
import com.novavm.app.ui.components.InteractiveGeoMap
import com.novavm.app.data.VmBackendType
import com.novavm.app.engine.AemuVmSettings
import com.novavm.app.ui.components.MapInteractionMode
import com.novavm.app.ui.components.NovaTag
import com.novavm.app.ui.components.StatusPill
import com.novavm.app.ui.theme.NovaPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val aemuDetailTabs = listOf(
    "Display & Perf",
    "Network & Devices",
    "Logcat & Logs"
)

private val qemuDetailTabs = listOf(
    "General & HW",
    "Identity & GPS",
    "Guest & Modules",
    "Logs, QMP & Ports"
)

@Composable
fun VmDetailScreen(
    state: NovaUiState,
    profileId: String,
    vm: NovaVmViewModel,
    onBack: () -> Unit,
    onOpenDisplay: (String) -> Unit,
    onOpenFloating: (String) -> Unit
) {
    val profile = state.vms.firstOrNull { it.id == profileId }
    if (profile == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(NovaPalette.Background)
                .padding(24.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = NovaPalette.TextPrimary
                )
            }
            Text("VM does not exist or has been deleted", color = NovaPalette.TextSecondary)
        }
        return
    }

    var tab by remember(profile.id) { mutableStateOf(0) }
    val runtime = state.runtimeOf(profile.id)
    val status = runtime?.status ?: VmStatus.STOPPED

    LaunchedEffect(profile.id) {
        vm.selectVm(profile.id)
        vm.refreshConsole(profile.id)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaPalette.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = NovaPalette.TextPrimary
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = profile.displayName,
                    color = NovaPalette.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 3.dp)
                ) {
                    NovaTag(profile.architecture.name, NovaPalette.Violet)
                    NovaTag(runtime?.backendName?.split(" ")?.first() ?: profile.backendType.name, NovaPalette.Cyan)
                    if (profile.backendType != VmBackendType.AEMU && profile.aemuImageId.isBlank()) {
                        NovaTag("VNC :${profile.vncPort}", NovaPalette.TextMuted)
                    }
                }
            }
            StatusPill(status)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionChip(
                icon = if (status == VmStatus.RUNNING || status == VmStatus.PAUSED ||
                    status == VmStatus.CONSOLE_ONLY
                ) {
                    Icons.Default.Stop
                } else {
                    Icons.Default.PlayArrow
                },
                label = if (status == VmStatus.RUNNING || status == VmStatus.PAUSED ||
                    status == VmStatus.CONSOLE_ONLY
                ) "Stop" else "Start",
                accent = if (status == VmStatus.RUNNING ||
                    status == VmStatus.CONSOLE_ONLY
                ) NovaPalette.Coral else NovaPalette.Emerald,
                onClick = {
                    val wasRunning = status == VmStatus.RUNNING || status == VmStatus.PAUSED || status == VmStatus.CONSOLE_ONLY
                    vm.toggleRunning(profile.id)
                    val isAemu = profile.backendType == VmBackendType.AEMU || profile.aemuImageId.isNotBlank()
                    if (!wasRunning && isAemu) {
                        onOpenDisplay(profile.id)
                    }
                }
            )
            ActionChip(Icons.Default.OpenInFull, "Fullscreen", NovaPalette.Cyan) {
                onOpenDisplay(profile.id)
            }
            ActionChip(Icons.Default.PictureInPictureAlt, "Floating", NovaPalette.Violet) {
                onOpenFloating(profile.id)
            }
        }

        val isAemu = profile.backendType == VmBackendType.AEMU || profile.aemuImageId.isNotBlank()
        val activeTabs = if (isAemu) aemuDetailTabs else qemuDetailTabs
        val safeTab = tab.coerceIn(0, activeTabs.lastIndex)

        ScrollableTabRow(
            selectedTabIndex = safeTab,
            containerColor = NovaPalette.Background,
            contentColor = NovaPalette.Cyan,
            edgePadding = 8.dp
        ) {
            activeTabs.forEachIndexed { index, title ->
                Tab(
                    selected = safeTab == index,
                    onClick = { tab = index },
                    text = {
                        Text(
                            text = title,
                            fontSize = 12.sp,
                            fontWeight = if (safeTab == index) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                )
            }
        }

        if (isAemu) {
            when (safeTab) {
                0 -> AemuDisplayPerfTab(profile, state, vm)
                1 -> AemuNetworkDevicesTab(profile, state, vm)
                else -> AemuDiagnosticsTab(profile, state, vm)
            }
        } else {
            when (safeTab) {
                0 -> HardwareTab(profile, vm)
                1 -> IdentityAndLocationTab(profile, state, vm)
                2 -> RootTab(profile, state, vm)
                else -> QemuDiagnosticsTab(profile, state, vm)
            }
        }
    }
}

// --------------------------------------------------------------------- tabs

@Composable
private fun HardwareTab(profile: VmProfile, vm: NovaVmViewModel) {
    // Keyed on the persisted sub-config, not just the id: an external update to
    // `profile.hardware` must re-sync the form instead of leaving stale drafts.
    val saved = profile.hardware
    var cpu by remember(profile.id, saved) { mutableStateOf(saved.cpuCores) }
    var ram by remember(profile.id, saved) { mutableStateOf(saved.ramMb) }
    var disk by remember(profile.id, saved) { mutableStateOf(saved.diskSizeGb) }
    var dpi by remember(profile.id, saved) { mutableStateOf(saved.dpi) }
    var fps by remember(profile.id, saved) { mutableStateOf(saved.targetFps) }
    var width by remember(profile.id, saved) { mutableStateOf(saved.width) }
    var height by remember(profile.id, saved) { mutableStateOf(saved.height) }
    var gpu by remember(profile.id, saved) { mutableStateOf(saved.gpuMode) }

    val presets = listOf(720 to 1280, 1080 to 1920, 1080 to 2400, 1280 to 720)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        DetailFormCard("Hardware Parameters") {
            DetailSlider("CPU Cores", "$cpu cores", cpu.toFloat(), 1f..8f, 6) {
                cpu = it.roundToInt().coerceIn(1, 8)
            }
            DetailSlider("Memory", "$ram MB", ram.toFloat(), 1024f..8192f, 0) {
                ram = (it / 256f).roundToInt() * 256
            }
            DetailSlider("Disk", "$disk GB", disk.toFloat(), 4f..64f, 59) {
                disk = it.roundToInt().coerceIn(4, 64)
            }
            DetailSlider("DPI", dpi.toString(), dpi.toFloat(), 160f..480f, 15) {
                dpi = ((it / 20f).roundToInt() * 20).coerceIn(160, 480)
            }
            Text("Resolution", color = NovaPalette.TextSecondary, fontSize = 12.sp)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { preset ->
                    FilterChip(
                        selected = width == preset.first && height == preset.second,
                        onClick = {
                            width = preset.first
                            height = preset.second
                        },
                        label = { Text("${preset.first}x${preset.second}", fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            var widthText by remember(width) { mutableStateOf(width.toString()) }
            var heightText by remember(height) { mutableStateOf(height.toString()) }
            var ramText by remember(ram) { mutableStateOf(ram.toString()) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = widthText,
                    onValueChange = { text ->
                        val digits = text.filter { it.isDigit() }.take(4)
                        widthText = digits
                        digits.toIntOrNull()?.takeIf { it in 320..4096 }?.let { width = it }
                    },
                    label = { Text("Width (px)", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { text ->
                        val digits = text.filter { it.isDigit() }.take(4)
                        heightText = digits
                        digits.toIntOrNull()?.takeIf { it in 320..4096 }?.let { height = it }
                    },
                    label = { Text("Height (px)", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = ramText,
                    onValueChange = { text ->
                        val digits = text.filter { it.isDigit() }.take(5)
                        ramText = digits
                        digits.toIntOrNull()?.takeIf { it in 256..32768 }?.let { ram = it }
                    },
                    label = { Text("RAM (MB)", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("Refresh Rate", color = NovaPalette.TextSecondary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 60, 90, 120).forEach { rate ->
                    FilterChip(
                        selected = fps == rate,
                        onClick = { fps = rate },
                        label = { Text("$rate", fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("GPU Mode", color = NovaPalette.TextSecondary, fontSize = 12.sp)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GpuMode.entries.forEach { mode ->
                    FilterChip(
                        selected = gpu == mode,
                        onClick = { gpu = mode },
                        label = { Text(mode.name, fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                vm.saveHardware(
                    profile.id,
                    VmHardwareConfig(
                        cpuCores = cpu,
                        ramMb = ram,
                        diskSizeGb = disk,
                        width = width,
                        height = height,
                        dpi = dpi,
                        targetFps = fps,
                        gpuMode = gpu
                    )
                )
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = NovaPalette.Cyan,
                contentColor = Color(0xFF04121C)
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Save Hardware Config")
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun SpoofTab(profile: VmProfile, vm: NovaVmViewModel) {
    // One-key new device / randomize / preset switch all rewrite `profile.deviceSpoof` externally;
    // keying on the value keeps the identity fields in step with what is on disk.
    val saved = profile.deviceSpoof
    var enabled by remember(profile.id, saved) { mutableStateOf(saved.enabled) }
    var presetName by remember(profile.id, saved) { mutableStateOf(saved.presetName) }
    var brand by remember(profile.id, saved) { mutableStateOf(saved.brand) }
    var manufacturer by remember(profile.id, saved) { mutableStateOf(saved.manufacturer) }
    var model by remember(profile.id, saved) { mutableStateOf(saved.model) }
    var device by remember(profile.id, saved) { mutableStateOf(saved.device) }
    var board by remember(profile.id, saved) { mutableStateOf(saved.board) }
    var imei by remember(profile.id, saved) { mutableStateOf(saved.imei) }
    var androidId by remember(profile.id, saved) { mutableStateOf(saved.androidId) }
    var wifiMac by remember(profile.id, saved) { mutableStateOf(saved.wifiMac) }
    var fingerprint by remember(profile.id, saved) { mutableStateOf(saved.buildFingerprint) }

    fun applyPreset(preset: DeviceSpoofConfig) {
        val generated = DeviceSpoofGenerator.forPreset(preset)
        presetName = generated.presetName
        brand = generated.brand
        manufacturer = generated.manufacturer
        model = generated.model
        device = generated.device
        board = generated.board
        imei = generated.imei
        androidId = generated.androidId
        wifiMac = generated.wifiMac
        fingerprint = generated.buildFingerprint
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        DetailFormCard("Spoofing & Presets") {
            DetailToggle("Enable Device Spoofing", enabled) { enabled = it }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DevicePresets.all.forEach { preset ->
                    FilterChip(
                        selected = presetName == preset.presetName,
                        onClick = { applyPreset(preset) },
                        label = { Text(preset.presetName, fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    val random = DeviceSpoofGenerator.randomIdentity()
                    enabled = true
                    applyPreset(random)
                },
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = NovaPalette.Amber,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Randomize Fingerprint", color = NovaPalette.Amber, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        DetailFormCard("Identity Fields") {
            DetailTextField("Brand", brand) { brand = it }
            DetailTextField("Manufacturer", manufacturer) { manufacturer = it }
            DetailTextField("Model", model) { model = it }
            DetailTextField("Device", device) { device = it }
            DetailTextField("Board", board) { board = it }
            DetailTextField("IMEI", imei) { imei = it }
            DetailTextField("Android ID", androidId) { androidId = it }
            DetailTextField("Wi-Fi MAC", wifiMac) { wifiMac = it }
            DetailTextField("Build Fingerprint", fingerprint) { fingerprint = it }
            Text(
                text = "Fields are written as resetprop commands in novavm_boot.sh and synced to QEMU SMBIOS.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                vm.saveDeviceSpoof(
                    profile.id,
                    DeviceSpoofConfig(
                        enabled = enabled,
                        presetName = presetName,
                        brand = brand,
                        manufacturer = manufacturer,
                        model = model,
                        device = device,
                        board = board,
                        imei = imei,
                        androidId = androidId,
                        wifiMac = wifiMac,
                        buildFingerprint = fingerprint
                    )
                )
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = NovaPalette.Cyan,
                contentColor = Color(0xFF04121C)
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Save Device Spoof")
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("One-Key New Device") {
            Text(
                text = "Resets both device IDs (IMEI / Android ID / Wi-Fi MAC) and SIM/network identity " +
                    "(IMSI / ICCID / GAID / Serial / Carrier / BSSID / Bluetooth MAC), " +
                    "and regenerates guest boot scripts.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
            Button(
                onClick = { vm.oneKeyNewDevice(profile.id) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Amber,
                    contentColor = Color(0xFF1A1206)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("One-Key New Device (Reset All IDs)", fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Extended Device Identity") {
            IdentityRow("IMSI", profile.extendedIdentity.imsi)
            IdentityRow("ICCID", profile.extendedIdentity.iccid)
            IdentityRow("GAID", profile.extendedIdentity.gaid)
            IdentityRow("Serial", profile.extendedIdentity.serialNumber)
            IdentityRow(
                label = "Carrier",
                value = listOf(profile.extendedIdentity.carrierName, profile.extendedIdentity.mccMnc)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            )
            IdentityRow("Phone", profile.extendedIdentity.phoneNumber)
            IdentityRow("Wi-Fi SSID", profile.extendedIdentity.wifiSsid)
            IdentityRow("Wi-Fi BSSID", profile.extendedIdentity.wifiBssid)
            IdentityRow("Bluetooth MAC", profile.extendedIdentity.bluetoothMac)
            Text(
                text = "Written to shared/novavm_vmos_ext.sh and synced to the guest on each boot.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun IdentityRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = NovaPalette.TextSecondary,
            fontSize = 11.sp,
            modifier = Modifier.width(88.dp)
        )
        Text(
            text = value.ifBlank { "—" },
            color = if (value.isBlank()) NovaPalette.TextMuted else NovaPalette.Cyan,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun RootTab(profile: VmProfile, state: NovaUiState, vm: NovaVmViewModel) {
    // Same rule as the other tabs: re-sync from the persisted sub-config so a
    // save (or a module import that rewrites `stagedModules`) lands in the UI.
    val savedRoot = profile.rootXposed
    var rootEnabled by remember(profile.id, savedRoot) { mutableStateOf(savedRoot.rootEnabled) }
    var xposedEnabled by remember(profile.id, savedRoot) { mutableStateOf(savedRoot.xposedEnabled) }
    var selinux by remember(profile.id, savedRoot) { mutableStateOf(savedRoot.selinuxPermissive) }
    var magiskHide by remember(profile.id, savedRoot) { mutableStateOf(savedRoot.magiskHideEnabled) }

    val savedGms = profile.gms
    var gmsEnabled by remember(profile.id, savedGms) { mutableStateOf(savedGms.enabled) }
    var microGMode by remember(profile.id, savedGms) { mutableStateOf(savedGms.microGMode) }
    var playStore by remember(profile.id, savedGms) { mutableStateOf(savedGms.playStoreEnabled) }
    var denyList by remember(profile.id, savedGms) { mutableStateOf(savedGms.zygiskDenyList) }
    // Draft text must survive config refreshes, so it only follows the VM id.
    var newDenyPackage by remember(profile.id) { mutableStateOf("") }

    val modulePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.stageModule(profile.id, uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        DetailFormCard("Permissions") {
            DetailToggle("Root (Magisk / su)", rootEnabled) { rootEnabled = it }
            DetailToggle("Xposed / LSPosed", xposedEnabled) { xposedEnabled = it }
            DetailToggle("SELinux Permissive Mode", selinux) { selinux = it }
            DetailToggle("MagiskHide", magiskHide) { magiskHide = it }
            Button(
                onClick = {
                    vm.saveRootXposed(
                        profile.id,
                        RootXposedConfig(
                            rootEnabled = rootEnabled,
                            xposedEnabled = xposedEnabled,
                            selinuxPermissive = selinux,
                            magiskHideEnabled = magiskHide,
                            stagedModules = profile.rootXposed.stagedModules
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Root / Xposed Config")
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Google Mobile Services (GMS / MicroG)") {
            DetailToggle("Enable GMS", gmsEnabled) { gmsEnabled = it }
            DetailToggle("MicroG Lightweight Mode", microGMode) { microGMode = it }
            DetailToggle("Play Store", playStore) { playStore = it }
            Text(
                text = "Zygisk DenyList (${denyList.size} package(s))",
                color = NovaPalette.TextSecondary,
                fontSize = 11.sp
            )
            if (denyList.isEmpty()) {
                Text(
                    text = "DenyList is empty: no packages are hidden in the guest.",
                    color = NovaPalette.TextMuted,
                    fontSize = 10.sp
                )
            } else {
                denyList.forEach { packageName ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = packageName,
                            color = NovaPalette.TextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { denyList = denyList.filterNot { it == packageName } },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Remove $packageName",
                                tint = NovaPalette.Coral,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newDenyPackage,
                    onValueChange = { newDenyPackage = it.trim() },
                    label = { Text("Add package name", fontSize = 11.sp) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        val candidate = newDenyPackage.trim()
                        if (candidate.isNotBlank() && denyList.none { it == candidate }) {
                            denyList = denyList + candidate
                            newDenyPackage = ""
                        }
                    },
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Add", fontSize = 11.sp) }
            }
            Button(
                onClick = {
                    vm.updateGms(
                        profile.id,
                        GmsConfig(
                            enabled = gmsEnabled,
                            microGMode = microGMode,
                            playStoreEnabled = playStore,
                            zygiskDenyList = denyList
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save GMS Config", fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Staged Modules (${state.modules.size})") {
            if (state.modules.isEmpty()) {
                Text(
                    text = "No Magisk / LSPosed modules imported yet.",
                    color = NovaPalette.TextMuted,
                    fontSize = 12.sp
                )
            } else {
                state.modules.forEach { module ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = module,
                            color = NovaPalette.TextPrimary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { vm.removeModule(profile.id, module) }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Remove module",
                                tint = NovaPalette.Coral,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = { modulePicker.launch(arrayOf("application/zip", "application/vnd.android.package-archive", "*/*")) },
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import Module (.zip / .apk)", fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("novavm_boot.sh Preview") {
            Text(
                text = state.bootScriptPreview.ifBlank { "# Generated after saving Root config" },
                color = NovaPalette.Emerald,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NovaPalette.Background)
                    .padding(10.dp)
            )
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun VmosTab(profile: VmProfile, vm: NovaVmViewModel) {
    val context = LocalContext.current

    // Keep-alive / sensor toggles persist immediately, so the local draft has to
    // follow the stored value or the switches desync from the profile.
    val savedKeepAlive = profile.keepAlive
    var keepAlive by remember(profile.id, savedKeepAlive) { mutableStateOf(savedKeepAlive) }
    val savedSensors = profile.sensors
    var sensors by remember(profile.id, savedSensors) { mutableStateOf(savedSensors) }
    var pinInput by remember(profile.id) { mutableStateOf("") }
    var pinError by remember(profile.id) { mutableStateOf<String?>(null) }

    val backupPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) vm.exportVmBackup(profile.id, uri)
    }

    fun applyPin(action: (String) -> Unit) {
        val pin = pinInput.trim()
        val validLength = pin.length in
            NovaVmViewModel.PRIVACY_PIN_MIN_LENGTH..NovaVmViewModel.PRIVACY_PIN_MAX_LENGTH
        if (!validLength || pin.any { !it.isDigit() }) {
            pinError = "Enter a 4-6 digit PIN"
            return
        }
        pinError = null
        action(pin)
        pinInput = ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        DetailFormCard("Screen-Off Keep-Alive") {
            DetailToggle("Keep running when screen is off", keepAlive.screenOffKeepAlive) { checked ->
                keepAlive = keepAlive.copy(screenOffKeepAlive = checked)
                vm.updateKeepAlive(profile.id, keepAlive.copy(screenOffKeepAlive = checked))
            }
            OutlinedButton(
                onClick = {
                    val intent = KeepAliveService.requestIgnoreBatteryOptimizationsIntent(context)
                    if (intent == null) {
                        Toast.makeText(context, "Already excluded from battery optimization", Toast.LENGTH_SHORT).show()
                    } else {
                        context.startActivity(intent)
                    }
                },
                shape = RoundedCornerShape(10.dp)
            ) { Text("Ignore Battery Optimizations", fontSize = 11.sp) }
            DetailToggle("Clipboard Sync (shared/clipboard.txt)", keepAlive.clipboardSyncEnabled) {
                keepAlive = keepAlive.copy(clipboardSyncEnabled = it)
            }
            DetailToggle("Lock Landscape by Default", keepAlive.landscapeLocked) {
                keepAlive = keepAlive.copy(landscapeLocked = it)
            }
            Button(
                onClick = { vm.updateKeepAlive(profile.id, keepAlive) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Keep-Alive Settings", fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Virtual Sensors & Battery") {
            DetailToggle("Custom Battery Level", sensors.batteryOverrideEnabled) {
                sensors = sensors.copy(batteryOverrideEnabled = it)
            }
            DetailSlider(
                label = "Battery Level",
                valueText = "${sensors.batteryLevel}%",
                value = sensors.batteryLevel.toFloat(),
                range = 5f..100f,
                steps = 18
            ) { sensors = sensors.copy(batteryLevel = it.roundToInt().coerceIn(5, 100)) }
            DetailToggle("Charging", sensors.batteryCharging) {
                sensors = sensors.copy(batteryCharging = it)
            }
            DetailSlider(
                label = "Battery Temp",
                valueText = String.format(Locale.US, "%.1f °C", sensors.batteryTempC),
                value = sensors.batteryTempC.coerceIn(20f, 45f),
                range = 20f..45f,
                steps = 24
            ) { sensors = sensors.copy(batteryTempC = (it * 10f).roundToInt() / 10f) }
            DetailToggle("Virtual Step Counter", sensors.stepCounterEnabled) {
                sensors = sensors.copy(stepCounterEnabled = it)
            }
            DetailSlider(
                label = "Daily Steps",
                valueText = "${sensors.dailySteps} steps",
                value = sensors.dailySteps.toFloat(),
                range = 0f..30000f,
                steps = 29
            ) { sensors = sensors.copy(dailySteps = (it / 1000f).roundToInt() * 1000) }
            DetailToggle("Virtual Camera", sensors.virtualCameraEnabled) {
                sensors = sensors.copy(virtualCameraEnabled = it)
            }
            DetailToggle("Virtual Microphone", sensors.virtualMicEnabled) {
                sensors = sensors.copy(virtualMicEnabled = it)
            }
            Button(
                onClick = { vm.updateSensors(profile.id, sensors) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Sensor Config", fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("VM Privacy Lock") {
            if (profile.privacyLock.enabled) {
                Text(
                    text = "Privacy lock enabled: a 4-6 digit PIN is required to open, start, or edit this VM.",
                    color = NovaPalette.Emerald,
                    fontSize = 11.sp
                )
            } else {
                Text(
                    text = "Privacy lock disabled. Set a PIN to protect opening, starting, and editing this VM.",
                    color = NovaPalette.TextMuted,
                    fontSize = 11.sp
                )
            }
            OutlinedTextField(
                value = pinInput,
                onValueChange = { input ->
                    pinInput = input.filter { it.isDigit() }.take(6)
                    pinError = null
                },
                label = { Text(if (profile.privacyLock.enabled) "New PIN" else "Privacy PIN") },
                singleLine = true,
                isError = pinError != null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            if (pinError != null) {
                Text(text = pinError.orEmpty(), color = NovaPalette.Coral, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { applyPin { pin -> vm.setPrivacyPin(profile.id, pin) } },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NovaPalette.Cyan,
                        contentColor = Color(0xFF04121C)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (profile.privacyLock.enabled) "Change PIN" else "Set Privacy PIN",
                        fontSize = 12.sp
                    )
                }
                if (profile.privacyLock.enabled) {
                    OutlinedButton(
                        onClick = { vm.disablePrivacyLock(profile.id) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Disable Lock", color = NovaPalette.Coral, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Full VM Backup Export") {
            Text(
                text = "Exports profile.json + shared/ + modules/ as a .nvmbak archive; " +
                    "large disk images are excluded.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
            Button(
                onClick = {
                    val suggested = profile.displayName.replace('/', '_').replace('\\', '_')
                    backupPicker.launch("$suggested.nvmbak")
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Violet.copy(alpha = 0.92f),
                    contentColor = Color(0xFF120A24)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export .nvmbak Backup", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun SnapshotLogTab(profile: VmProfile, state: NovaUiState, vm: NovaVmViewModel) {
    var showCreate by remember { mutableStateOf(false) }
    var snapshotName by remember { mutableStateOf("Snapshot") }
    val log = state.consoleLog

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        DetailFormCard("Snapshots (${profile.snapshots.size})") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showCreate = true },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Create Snapshot", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { vm.refreshConsole(profile.id) },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Refresh Logs", fontSize = 12.sp)
                }
            }
            if (profile.snapshots.isEmpty()) {
                Text(
                    text = "No snapshots yet. Create a baseline snapshot before booting.",
                    color = NovaPalette.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                profile.snapshots.forEach { snapshot ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = snapshot.name,
                                color = NovaPalette.TextPrimary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "ID ${snapshot.id.take(8)}",
                                color = NovaPalette.TextMuted,
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(onClick = { vm.restoreSnapshot(profile.id, snapshot.id) }) {
                            Icon(
                                Icons.Default.Restore,
                                contentDescription = "Restore",
                                tint = NovaPalette.Cyan,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(onClick = { vm.deleteSnapshot(profile.id, snapshot.id) }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = NovaPalette.Coral,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Console Log (${log.size})") {
            if (log.isEmpty()) {
                Text(
                    text = "Live console output will appear here once the VM starts.",
                    color = NovaPalette.TextMuted,
                    fontSize = 12.sp
                )
            } else {
                val clipboard = LocalClipboardManager.current
                val context = LocalContext.current
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(log.joinToString("\n")))
                        Toast.makeText(context, "Copied ${log.size} log lines", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Copy All Logs", fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(NovaPalette.Background)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    log.takeLast(40).forEach { line ->
                        Text(
                            text = line,
                            color = when {
                                line.startsWith("[FAIL]") -> NovaPalette.Coral
                                line.startsWith("[ OK ]") -> NovaPalette.Emerald
                                else -> NovaPalette.TextSecondary
                            },
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(40.dp))
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Create Snapshot") },
            text = {
                OutlinedTextField(
                    value = snapshotName,
                    onValueChange = { snapshotName = it },
                    label = { Text("Snapshot Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showCreate = false
                    vm.createSnapshot(profile.id, snapshotName)
                }) { Text("Create", color = NovaPalette.Cyan) }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text("Cancel") }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }
}

// --------------------------------------------------------------- terminal & ports

/** Max lines rendered at once in the terminal card (older entries remain in the ViewModel). */
private const val QMP_VISIBLE_LINES = 30

@Composable
private fun TerminalPortTab(profile: VmProfile, vm: NovaVmViewModel) {
    val storageStats by vm.storageStats.collectAsState()
    val qmpHistory by vm.qmpHistory.collectAsState()

    LaunchedEffect(profile.id) { vm.refreshStorageStats(profile.id) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        StorageTelemetryCard(
            stats = storageStats[profile.id],
            onRefresh = { vm.refreshStorageStats(profile.id) }
        )
        Spacer(Modifier.height(14.dp))
        PortForwardCard(profile = profile, vm = vm)
        Spacer(Modifier.height(14.dp))
        QmpConsoleCard(
            profile = profile,
            history = qmpHistory[profile.id].orEmpty(),
            vm = vm
        )
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun StorageTelemetryCard(stats: VmStorageStats?, onRefresh: () -> Unit) {
    DetailFormCard("Storage Telemetry") {
        if (stats == null) {
            Text(
                text = "Scanning VM directory…",
                color = NovaPalette.TextMuted,
                fontSize = 12.sp
            )
        } else {
            TelemetryRow("VM Directory Total", VmTelemetryMonitor.formatBytes(stats.vmDirBytes))
            TelemetryRow("Disk Image Size", VmTelemetryMonitor.formatBytes(stats.diskImageBytes))
            TelemetryRow("Shared Folder Size", VmTelemetryMonitor.formatBytes(stats.sharedDirBytes))
            TelemetryRow("Modules Folder Size", VmTelemetryMonitor.formatBytes(stats.modulesDirBytes))
            TelemetryRow("Snapshots", "${stats.snapshotCount}")
            if (stats.diskImageIsExternal) {
                Text(
                    text = "Disk image resides outside the VM directory and is not counted in directory total.",
                    color = NovaPalette.TextMuted,
                    fontSize = 10.sp
                )
            }
        }
        OutlinedButton(onClick = onRefresh, shape = RoundedCornerShape(10.dp)) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = NovaPalette.Cyan,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text("Refresh", color = NovaPalette.Cyan, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = NovaPalette.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            color = NovaPalette.Cyan,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun PortForwardCard(profile: VmProfile, vm: NovaVmViewModel) {
    val context = LocalContext.current
    var label by remember(profile.id) { mutableStateOf("") }
    var protocol by remember(profile.id) { mutableStateOf(ForwardProtocol.TCP) }
    var hostPort by remember(profile.id) { mutableStateOf("") }
    var guestPort by remember(profile.id) { mutableStateOf("") }

    val rules = profile.portForwards

    DetailFormCard("Custom Port Forwarding (${rules.size})") {
        Text(
            text = "Rules bind to 127.0.0.1 only and are never exposed to the LAN; host port must be ≥ " +
                "${PortForwardRule.MIN_HOST_PORT} (lower ports are reserved). Changes take effect on next boot.",
            color = NovaPalette.TextMuted,
            fontSize = 10.sp
        )

        Text("Quick Presets", color = NovaPalette.TextSecondary, fontSize = 12.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactAction("SSH", NovaPalette.Cyan) {
                vm.addPortForward(profile.id, PortForwardPresets.ssh(id = vm.newRuleId()))
            }
            CompactAction("HTTP", NovaPalette.Emerald) {
                vm.addPortForward(profile.id, PortForwardPresets.http(id = vm.newRuleId()))
            }
            CompactAction("HTTPS", NovaPalette.Violet) {
                vm.addPortForward(profile.id, PortForwardPresets.https(id = vm.newRuleId()))
            }
            CompactAction("Frida", NovaPalette.Amber) {
                vm.addPortForward(profile.id, PortForwardPresets.frida(id = vm.newRuleId()))
            }
        }

        Text("Custom Rule", color = NovaPalette.TextSecondary, fontSize = 12.sp)
        DetailTextField("Label (e.g. SSH Debug)", label) { label = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ForwardProtocol.entries.forEach { entry ->
                FilterChip(
                    selected = protocol == entry,
                    onClick = { protocol = entry },
                    label = { Text(entry.displayName, fontSize = 11.sp) },
                    colors = detailChipColors()
                )
            }
        }
        DetailTextField("Host Port (≥1024)", hostPort) {
            hostPort = it.filter(Char::isDigit).take(5)
        }
        DetailTextField("Guest Port", guestPort) {
            guestPort = it.filter(Char::isDigit).take(5)
        }
        Button(
            onClick = {
                val host = hostPort.toIntOrNull()
                val guest = guestPort.toIntOrNull()
                if (host == null || guest == null) {
                    Toast.makeText(context, "Please enter both host and guest ports", Toast.LENGTH_SHORT).show()
                    return@Button
                }
                vm.addPortForward(
                    profile.id,
                    PortForwardRule(
                        id = vm.newRuleId(),
                        label = label.ifBlank { "${protocol.displayName} $host → $guest" },
                        protocol = protocol,
                        hostPort = host,
                        guestPort = guest
                    )
                )
                label = ""
                hostPort = ""
                guestPort = ""
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = NovaPalette.Cyan,
                contentColor = Color(0xFF04121C)
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add Forward Rule", fontSize = 12.sp)
        }

        if (rules.isEmpty()) {
            Text(
                text = "No port-forwarding rules yet. Added rules are saved to the profile and passed as QEMU hostfwd arguments on next boot.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        } else {
            rules.forEach { rule ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = rule.label,
                            color = NovaPalette.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = rule.summary(),
                            color = if (rule.enabled) NovaPalette.Cyan else NovaPalette.TextMuted,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2
                        )
                        rule.validationMessage()?.let { message ->
                            Text(text = message, color = NovaPalette.Coral, fontSize = 9.sp)
                        }
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { vm.togglePortForward(profile.id, rule.id) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF04121C),
                            checkedTrackColor = NovaPalette.Cyan,
                            uncheckedTrackColor = NovaPalette.SurfaceMuted
                        )
                    )
                    IconButton(onClick = { vm.removePortForward(profile.id, rule.id) }) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete rule",
                            tint = NovaPalette.Coral,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QmpConsoleCard(
    profile: VmProfile,
    history: List<QmpConsoleEntry>,
    vm: NovaVmViewModel
) {
    var command by remember(profile.id) { mutableStateOf("") }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    val submit = {
        val raw = command
        if (raw.isNotBlank()) {
            vm.executeQmpCommand(profile.id, raw)
            command = ""
        }
    }

    DetailFormCard("QMP Monitor Console") {
        Text(
            text = "Commands are sent via human-monitor-command; while the VM is stopped, offline mode echoes what would be sent.",
            color = NovaPalette.TextMuted,
            fontSize = 10.sp
        )

        Text("Quick Commands", color = NovaPalette.TextSecondary, fontSize = 12.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QmpTerminalController.quickCommands.forEach { (chipLabel, hmp) ->
                CompactAction(chipLabel, NovaPalette.Violet) {
                    vm.executeQmpCommand(profile.id, hmp)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                label = { Text("HMP command (e.g. info block)", fontSize = 11.sp) },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                ),
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = submit, shape = RoundedCornerShape(10.dp)) {
                Text("Run", color = NovaPalette.Cyan, fontSize = 12.sp)
            }
        }

        Text(
            text = "Console History (${history.size})",
            color = NovaPalette.TextSecondary,
            fontSize = 12.sp
        )
        if (history.isEmpty()) {
            Text(
                text = "No commands yet; live QEMU output will appear here once the VM is running.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NovaPalette.Background)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                history.takeLast(QMP_VISIBLE_LINES).forEach { entry ->
                    Text(
                        text = entry.echoLine(),
                        color = NovaPalette.Cyan,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = entry.response.trimEnd(),
                        color = if (entry.isError) NovaPalette.Coral else NovaPalette.TextSecondary,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 12.sp
                    )
                    Text(
                        text = timeFormat.format(Date(entry.timestampMs)),
                        color = NovaPalette.TextMuted,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ helpers

@Composable
private fun VirtualLocationTab(profile: VmProfile, state: NovaUiState, vm: NovaVmViewModel) {
    val gps = profile.virtualLocation
    var enabled by remember(profile.id, gps) { mutableStateOf(gps.enabled) }
    var presetName by remember(profile.id, gps) { mutableStateOf(gps.presetName) }
    var latText by remember(profile.id, gps) { mutableStateOf(formatCoordinate(gps.latitude)) }
    var lonText by remember(profile.id, gps) { mutableStateOf(formatCoordinate(gps.longitude)) }
    var altText by remember(profile.id, gps) {
        mutableStateOf(String.format(Locale.US, "%.1f", gps.altitude))
    }
    var accuracyText by remember(profile.id, gps) {
        mutableStateOf(String.format(Locale.US, "%.1f", gps.accuracyMeters))
    }
    var speedText by remember(profile.id, gps) {
        mutableStateOf(String.format(Locale.US, "%.2f", gps.speedMps))
    }
    var mode by remember(profile.id, gps) { mutableStateOf(gps.mode) }
    var jitter by remember(profile.id, gps) { mutableStateOf(gps.jitterEnabled) }
    var stepMeters by remember(profile.id) { mutableStateOf(20f) }
    var nmeaOpen by remember(profile.id) { mutableStateOf(false) }
    var copied by remember(profile.id) { mutableStateOf(false) }
    var mapMode by remember(profile.id) { mutableStateOf(MapInteractionMode.PICK) }
    var tileSource by remember(profile.id) { mutableStateOf(MapTileSource.AMAP) }

    val playbackStates by vm.routePlaybackStates.collectAsState()
    val playback = playbackStates[profile.id]

    fun draft(): VirtualLocationConfig = VirtualLocationConfig(
        enabled = enabled,
        presetName = presetName,
        // `"NaN"` / `"Infinity"` are accepted by toDoubleOrNull(), and a non-finite
        // coordinate would be persisted as 0.0 — teleporting the user to the Gulf
        // of Guinea after a typo. Keep the last good value for anything non-finite.
        latitude = latText.toDoubleOrNull()?.takeIf { it.isFinite() } ?: gps.latitude,
        longitude = lonText.toDoubleOrNull()?.takeIf { it.isFinite() } ?: gps.longitude,
        altitude = altText.toDoubleOrNull()?.takeIf { it.isFinite() } ?: gps.altitude,
        accuracyMeters = accuracyText.toFloatOrNull()?.takeIf { it.isFinite() }
            ?: gps.accuracyMeters,
        speedMps = speedText.toFloatOrNull()?.takeIf { it.isFinite() } ?: gps.speedMps,
        bearingDegrees = gps.bearingDegrees,
        mode = mode,
        jitterEnabled = jitter,
        routeWaypoints = gps.routeWaypoints,
        loopMode = gps.loopMode
    )

    val config = draft()
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        DetailFormCard("Virtual Location Control") {
            DetailToggle("Enable Virtual Location", enabled) { checked ->
                enabled = checked
                vm.updateVirtualLocation(profile.id, draft().copy(enabled = checked))
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NovaTag(
                    text = if (enabled) "GPS On" else "GPS Off",
                    color = if (enabled) NovaPalette.Emerald else NovaPalette.TextMuted
                )
                NovaTag(modeLabel(mode), NovaPalette.Cyan)
                NovaTag(if (jitter) "Jitter ±2m" else "Fixed Coords", NovaPalette.Violet)
                NovaTag("NMEA 0183", NovaPalette.Amber)
            }
            Text(
                text = "${presetName.ifBlank { "Custom Coordinates" }} · " +
                    "${formatCoordinate(config.latitude)}, ${formatCoordinate(config.longitude)} · " +
                    "Alt ${String.format(Locale.US, "%.1f", config.altitude)}m",
                color = NovaPalette.TextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        Spacer(Modifier.height(14.dp))
        InteractiveGeoMap(
            resetKey = profile.id,
            centerLat = config.latitude,
            centerLon = config.longitude,
            accuracyMeters = config.accuracyMeters,
            routeWaypoints = config.routeWaypoints,
            currentPoint = GeoPoint(
                latitude = config.latitude,
                longitude = config.longitude,
                altitude = config.altitude,
                label = config.presetName
            ),
            bearingDegrees = playback?.bearingDegrees ?: config.bearingDegrees,
            interactionMode = mapMode,
            tileSource = tileSource,
            onInteractionModeChange = { mapMode = it },
            onTileSourceChange = { tileSource = it },
            onPickLocation = { point ->
                enabled = true
                presetName = "Map Pin"
                latText = formatCoordinate(point.latitude)
                lonText = formatCoordinate(point.longitude)
                vm.pickMapLocation(profile.id, point)
            },
            onAddWaypoint = { point ->
                enabled = true
                vm.addRouteWaypoint(profile.id, point)
            }
        )
        Text(
            text = "\"Pick Pin\": tap map to teleport immediately; \"Plan Route\": tap to add waypoints. " +
                "Supports pinch zoom, pan, and offline grid.",
            color = NovaPalette.TextMuted,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 8.dp)
        )

        Spacer(Modifier.height(14.dp))
        RouteSimulationCard(
            profile = profile,
            playback = playback,
            speedMps = config.speedMps,
            onSpeedPreset = { metersPerSecond ->
                speedText = String.format(Locale.US, "%.2f", metersPerSecond)
                vm.setRouteSpeed(profile.id, metersPerSecond)
            },
            onSpeedCommit = { metersPerSecond ->
                speedText = String.format(Locale.US, "%.2f", metersPerSecond)
                vm.setRouteSpeed(profile.id, metersPerSecond)
            },
            onLoopMode = { loop -> vm.setRouteLoopMode(profile.id, loop) },
            onUndo = {
                vm.removeRouteWaypoint(profile.id, config.routeWaypoints.lastIndex)
            },
            onClear = { vm.clearRouteWaypoints(profile.id) },
            onGenerate = { vm.generateSampleRoute(profile.id) },
            onStart = { vm.startRouteSimulation(profile.id) },
            onPause = { vm.pauseRouteSimulation(profile.id) },
            onReset = { vm.resetRouteSimulation(profile.id) },
            onRemoveWaypoint = { index -> vm.removeRouteWaypoint(profile.id, index) }
        )

        Spacer(Modifier.height(14.dp))
        DetailFormCard("City Presets · One-Tap Teleport") {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LocationPresets.all.forEach { preset ->
                    FilterChip(
                        selected = presetName == preset.presetName,
                        onClick = {
                            presetName = preset.presetName
                            latText = formatCoordinate(preset.latitude)
                            lonText = formatCoordinate(preset.longitude)
                            altText = String.format(Locale.US, "%.1f", preset.altitude)
                            enabled = true
                            vm.updateVirtualLocation(
                                profile.id,
                                draft().copy(
                                    enabled = true,
                                    presetName = preset.presetName,
                                    latitude = preset.latitude,
                                    longitude = preset.longitude,
                                    altitude = preset.altitude
                                )
                            )
                        },
                        label = { Text(preset.presetName, fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Coordinates & Signal") {
            DetailTextField("Latitude", latText) { latText = it }
            DetailTextField("Longitude", lonText) { lonText = it }
            DetailTextField("Altitude (m)", altText) { altText = it }
            DetailTextField("Accuracy (m)", accuracyText) { accuracyText = it }
            DetailTextField("Speed (m/s)", speedText) { speedText = it }
            DetailToggle("Random Micro-Jitter (±2m)", jitter) { jitter = it }
            Text("Mode", color = NovaPalette.TextSecondary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VirtualLocationMode.entries.forEach { entry ->
                    FilterChip(
                        selected = mode == entry,
                        onClick = { mode = entry },
                        label = { Text(modeLabel(entry), fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("Live Joystick · Step Nudge") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5f, 20f, 100f, 500f).forEach { step ->
                    FilterChip(
                        selected = stepMeters == step,
                        onClick = { stepMeters = step },
                        label = { Text("${step.roundToInt()}m", fontSize = 11.sp) },
                        colors = detailChipColors()
                    )
                }
            }
            GpsDirectionPad(
                stepMeters = stepMeters,
                onStep = { bearing ->
                    enabled = true
                    vm.nudgeVirtualLocation(profile.id, bearing, stepMeters)
                }
            )
            Text(
                text = "Each tap writes novavm_gps.nmea immediately and refreshes persist.novavm.gps.*.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        }

        Spacer(Modifier.height(14.dp))
        DetailFormCard("NMEA-0183 Live Feed") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { nmeaOpen = !nmeaOpen }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sentences & ADB Inject Command Preview",
                    color = NovaPalette.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (nmeaOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (nmeaOpen) "Collapse" else "Expand",
                    tint = NovaPalette.TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = nmeaOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val payload = state.gpsNmeaLines.joinToString("\n") +
                        "\n" + state.gpsAdbCommand
                    Text(
                        text = payload.ifBlank { "# Enable and save location to generate NMEA sentences" },
                        color = NovaPalette.Emerald,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 13.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(NovaPalette.Background)
                            .padding(10.dp)
                    )
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(payload))
                            copied = true
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (copied) "Copied" else "Copy Feed", fontSize = 11.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { vm.updateVirtualLocation(profile.id, draft()) },
            colors = ButtonDefaults.buttonColors(
                containerColor = NovaPalette.Cyan,
                contentColor = Color(0xFF04121C)
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Save & Sync Virtual Location")
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun RouteSimulationCard(
    profile: VmProfile,
    playback: RoutePlaybackState?,
    speedMps: Float,
    onSpeedPreset: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    onLoopMode: (RouteLoopMode) -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onGenerate: () -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onReset: () -> Unit,
    onRemoveWaypoint: (Int) -> Unit
) {
    val gps = profile.virtualLocation
    val waypoints = gps.routeWaypoints
    val selectedSpeed = speedMps.coerceIn(0.5f, 35f)

    DetailFormCard("Route Simulation") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NovaTag("${waypoints.size} Waypoints", NovaPalette.Cyan)
            NovaTag(loopModeLabel(gps.loopMode), NovaPalette.Violet)
            NovaTag(
                text = if (playback?.isPlaying == true) "Playing" else "Idle",
                color = if (playback?.isPlaying == true) NovaPalette.Emerald else NovaPalette.TextMuted
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactAction("Undo Point", NovaPalette.TextSecondary, onUndo)
            CompactAction("Clear Route", NovaPalette.Coral, onClear)
            CompactAction("Sample Route", NovaPalette.Amber, onGenerate)
        }

        Text("Speed Presets", color = NovaPalette.TextSecondary, fontSize = 11.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            speedPresets.forEach { (label, metersPerSecond) ->
                FilterChip(
                    selected = abs(selectedSpeed - metersPerSecond) < 0.06f,
                    onClick = { onSpeedPreset(metersPerSecond) },
                    label = { Text(label, fontSize = 10.sp) },
                    colors = detailChipColors()
                )
            }
        }

        var sliderSpeed by remember(profile.id, selectedSpeed) {
            mutableStateOf(selectedSpeed)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Custom Speed", color = NovaPalette.TextSecondary, fontSize = 11.sp)
            Text(
                text = String.format(Locale.US, "%.1f m/s", sliderSpeed),
                color = NovaPalette.Cyan,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Slider(
            value = sliderSpeed,
            onValueChange = { sliderSpeed = it },
            onValueChangeFinished = { onSpeedCommit(sliderSpeed) },
            valueRange = 0.5f..35f,
            colors = SliderDefaults.colors(
                thumbColor = NovaPalette.Cyan,
                activeTrackColor = NovaPalette.Cyan,
                inactiveTrackColor = NovaPalette.SurfaceMuted
            )
        )

        Text("Loop Mode", color = NovaPalette.TextSecondary, fontSize = 11.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RouteLoopMode.entries.forEach { loop ->
                FilterChip(
                    selected = gps.loopMode == loop,
                    onClick = { onLoopMode(loop) },
                    label = { Text(loopModeLabel(loop), fontSize = 10.sp) },
                    colors = detailChipColors()
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = onStart,
                enabled = waypoints.size >= 2,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Start", fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = onPause,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    Icons.Default.Pause,
                    contentDescription = null,
                    tint = NovaPalette.Amber,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("Pause", color = NovaPalette.Amber, fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = onReset,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = null,
                    tint = NovaPalette.TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("Reset", fontSize = 11.sp)
            }
        }

        val totalMeters = playback?.takeIf { it.hasRoute }?.totalMeters
            ?: GeoMath.totalRouteDistanceMeters(waypoints)
        val progress = playback?.progressFraction ?: 0f
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = NovaPalette.Cyan,
            trackColor = NovaPalette.SurfaceMuted
        )
        Text(
            text = if (playback != null) {
                RouteSimulator.progressText(playback)
            } else {
                String.format(
                    Locale.US,
                    "Traveled 0m / Total %.0fm · Heading %.0f°",
                    totalMeters,
                    gps.bearingDegrees
                )
            },
            color = NovaPalette.TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )

        if (waypoints.isEmpty()) {
            Text(
                text = "No route planned yet. Switch to \"Plan Route\" to tap waypoints on the map, or tap \"Sample Route\".",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        } else {
            waypoints.forEachIndexed { index, waypoint ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}",
                        color = NovaPalette.Cyan,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(18.dp)
                    )
                    Text(
                        text = "${formatCoordinate(waypoint.latitude)}, " +
                            formatCoordinate(waypoint.longitude),
                        color = NovaPalette.TextPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { onRemoveWaypoint(index) },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete waypoint ${index + 1}",
                            tint = NovaPalette.Coral,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

private val speedPresets: List<Pair<String, Float>> = listOf(
    "Walk 5km/h" to 1.4f,
    "Run 11km/h" to 3.0f,
    "Bike 20km/h" to 5.5f,
    "Drive 60km/h" to 16.7f
)

@Composable
private fun CompactAction(label: String, color: Color, onClick: () -> Unit) {
    Text(
        text = label,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.30f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    )
}

@Composable
private fun GpsDirectionPad(stepMeters: Float, onStep: (Float) -> Unit) {
    val rows = listOf(
        listOf(Triple("NW", "↖", 315f), Triple("N", "↑", 0f), Triple("NE", "↗", 45f)),
        listOf(Triple("W", "←", 270f), Triple("E", "→", 90f)),
        listOf(Triple("SW", "↙", 225f), Triple("S", "↓", 180f), Triple("SE", "↘", 135f))
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEachIndexed { index, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (index == 1) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(NovaPalette.CyanSoft.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${stepMeters.roundToInt()}m",
                            color = NovaPalette.Cyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                row.forEach { (label, arrow, bearing) ->
                    GpsPadButton(label = label, arrow = arrow) { onStep(bearing) }
                }
            }
        }
    }
}

@Composable
private fun GpsPadButton(label: String, arrow: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .size(58.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(NovaPalette.SurfaceMuted.copy(alpha = 0.75f))
            .border(1.dp, NovaPalette.Cyan.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(text = arrow, color = NovaPalette.Cyan, fontSize = 15.sp)
        Text(text = label, color = NovaPalette.TextSecondary, fontSize = 8.sp)
    }
}

private fun modeLabel(mode: VirtualLocationMode): String = when (mode) {
    VirtualLocationMode.STATIC -> "Static"
    VirtualLocationMode.ROUTE_WALK -> "Route"
    VirtualLocationMode.JOYSTICK -> "Joystick"
}

private fun loopModeLabel(mode: RouteLoopMode): String = when (mode) {
    RouteLoopMode.ONCE -> "Once"
    RouteLoopMode.LOOP -> "Loop"
    RouteLoopMode.PING_PONG -> "Ping-Pong"
}

private fun formatCoordinate(value: Double): String =
    String.format(Locale.US, "%.6f", value)

@Composable
private fun DetailFormCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = NovaPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
private fun DetailSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = NovaPalette.TextSecondary, fontSize = 12.sp)
        Text(
            text = valueText,
            color = NovaPalette.Cyan,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
    Slider(
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onChange,
        valueRange = range,
        steps = steps,
        colors = SliderDefaults.colors(
            thumbColor = NovaPalette.Cyan,
            activeTrackColor = NovaPalette.Cyan,
            inactiveTrackColor = NovaPalette.SurfaceMuted
        )
    )
}

@Composable
private fun DetailToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = NovaPalette.TextPrimary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF04121C),
                checkedTrackColor = NovaPalette.Cyan,
                uncheckedTrackColor = NovaPalette.SurfaceMuted
            )
        )
    }
}

@Composable
private fun DetailTextField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun detailChipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = NovaPalette.Cyan.copy(alpha = 0.18f),
    selectedLabelColor = NovaPalette.Cyan,
    labelColor = NovaPalette.TextSecondary,
    containerColor = NovaPalette.SurfaceMuted.copy(alpha = 0.4f)
)


@Composable
private fun IdentityAndLocationTab(
    profile: VmProfile,
    state: NovaUiState,
    vm: NovaVmViewModel
) {
    var subTab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                label = { Text("Device Identity", fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                label = { Text("Virtual GPS & Map", fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
        }
        Box(Modifier.weight(1f)) {
            if (subTab == 0) {
                SpoofTab(profile, vm)
            } else {
                VirtualLocationTab(profile, state, vm)
            }
        }
    }
}

@Composable
private fun QemuDiagnosticsTab(
    profile: VmProfile,
    state: NovaUiState,
    vm: NovaVmViewModel
) {
    var subTab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                label = { Text("Snapshots & Logs", fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                label = { Text("QMP & Ports", fontSize = 12.sp) },
                modifier = Modifier.weight(1f)
            )
        }
        Box(Modifier.weight(1f)) {
            if (subTab == 0) {
                SnapshotLogTab(profile, state, vm)
            } else {
                TerminalPortTab(profile, vm)
            }
        }
    }
}

@Composable
private fun AemuDiagnosticsTab(
    profile: VmProfile,
    state: NovaUiState,
    vm: NovaVmViewModel
) {
    val clipboard = LocalClipboardManager.current
    val runtime = state.runtimeOf(profile.id)
    var showLogcat by remember { mutableStateOf(true) }
    val buffers = listOf("main", "system", "radio")

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "AEMU Engine Diagnostics",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Image ID: ${profile.aemuImageId.ifBlank { "(unassigned)" }}",
                        color = NovaPalette.TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Status: ${runtime?.status?.name ?: "STOPPED"} · Backend: ${runtime?.backendName ?: "AEMU"}",
                        color = NovaPalette.TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    if (!runtime?.errorMessage.isNullOrBlank()) {
                        Text(
                            text = "Error: ${runtime?.errorMessage}",
                            color = NovaPalette.Coral,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = showLogcat,
                    onClick = { showLogcat = true },
                    label = { Text("Guest Logcat (${state.guestLogcat.size})", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = !showLogcat,
                    onClick = { showLogcat = false },
                    label = { Text("Engine Console (${state.consoleLog.size})", fontSize = 12.sp) }
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    val lines = if (showLogcat) state.guestLogcat else state.consoleLog
                    clipboard.setText(AnnotatedString(lines.joinToString("\n")))
                }) {
                    Text("Copy", color = NovaPalette.Cyan, fontSize = 12.sp)
                }
            }
        }

        if (showLogcat) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    buffers.forEach { buf ->
                        FilterChip(
                            selected = state.guestLogcatBuffer == buf,
                            onClick = { vm.setGuestLogcatBuffer(buf) },
                            label = { Text(buf, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        item {
            val lines = if (showLogcat) state.guestLogcat.takeLast(120) else state.consoleLog.takeLast(120)
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0A0F14)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp)) {
                    if (lines.isEmpty()) {
                        Text(
                            text = if (showLogcat) {
                                "No guest logcat records yet. Start the AEMU VM to stream dev/log/${state.guestLogcatBuffer}."
                            } else {
                                "No engine console logs yet."
                            },
                            color = NovaPalette.TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    } else {
                        Text(
                            text = lines.joinToString("\n"),
                            color = NovaPalette.TextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.sp
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun AemuSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = NovaPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = NovaPalette.TextMuted, fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF04121C),
                checkedTrackColor = NovaPalette.Cyan,
                uncheckedTrackColor = NovaPalette.SurfaceMuted
            )
        )
    }
}

@Composable
private fun AemuDisplayPerfTab(profile: VmProfile, state: NovaUiState, vm: NovaVmViewModel) {
    val imageId = profile.aemuImageId
    val persisted = state.aemuSettings[imageId] ?: remember(profile.id, imageId) { vm.loadAemuSettings(imageId) }
    val hostMetrics = remember { vm.hostDisplayMetrics() }
    var s by remember(profile.id, imageId, persisted) { mutableStateOf(persisted) }
    var widthText by remember(s.width) { mutableStateOf(s.width.toString()) }
    var heightText by remember(s.height) { mutableStateOf(s.height.toString()) }
    var dpiText by remember(s.density) { mutableStateOf(s.density.toString()) }
    var ramText by remember(s.ramMb) { mutableStateOf(s.ramMb.toString()) }

    val presets = listOf(540 to 960, 720 to 1280, 1080 to 1920, 1080 to 2400)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Display & Resolution (image.json)",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        presets.forEach { (pw, ph) ->
                            FilterChip(
                                selected = !s.hostResolution && s.width == pw && s.height == ph,
                                enabled = !s.hostResolution,
                                onClick = {
                                    s = s.copy(width = pw, height = ph, hostResolution = false)
                                    widthText = pw.toString()
                                    heightText = ph.toString()
                                },
                                label = { Text("${pw}x${ph}", fontSize = 11.sp) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = if (s.hostResolution) hostMetrics.first.toString() else widthText,
                            enabled = !s.hostResolution,
                            onValueChange = { t ->
                                val d = t.filter { it.isDigit() }.take(4)
                                widthText = d
                                d.toIntOrNull()?.takeIf { it in 320..4096 }?.let { s = s.copy(width = it) }
                            },
                            label = { Text("Width", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = if (s.hostResolution) hostMetrics.second.toString() else heightText,
                            enabled = !s.hostResolution,
                            onValueChange = { t ->
                                val d = t.filter { it.isDigit() }.take(4)
                                heightText = d
                                d.toIntOrNull()?.takeIf { it in 320..4096 }?.let { s = s.copy(height = it) }
                            },
                            label = { Text("Height", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = if (s.hostResolution) hostMetrics.third.toString() else dpiText,
                            enabled = !s.hostResolution,
                            onValueChange = { t ->
                                val d = t.filter { it.isDigit() }.take(3)
                                dpiText = d
                                d.toIntOrNull()?.takeIf { it in 120..640 }?.let { s = s.copy(density = it) }
                            },
                            label = { Text("DPI", fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 60, 90, 120).forEach { hz ->
                            FilterChip(
                                selected = s.fbHz == hz,
                                onClick = { s = s.copy(fbHz = hz) },
                                label = { Text("${hz}Hz", fontSize = 11.sp) }
                            )
                        }
                    }
                    AemuSwitchRow(
                        title = "Match Host Resolution",
                        subtitle = if (s.hostResolution) {
                            "Using phone's native screen (${hostMetrics.first}x${hostMetrics.second} @ ${hostMetrics.third} DPI)"
                        } else {
                            "Use phone's native screen (${hostMetrics.first}x${hostMetrics.second} @ ${hostMetrics.third} DPI)"
                        },
                        checked = s.hostResolution,
                        onCheckedChange = { enabled ->
                            s = if (enabled) {
                                s.copy(
                                    hostResolution = true,
                                    width = hostMetrics.first,
                                    height = hostMetrics.second,
                                    density = hostMetrics.third
                                )
                            } else {
                                s.copy(hostResolution = false)
                            }
                        }
                    )
                    AemuSwitchRow("1x Pixel Scaling", "Render guest at exact 1:1 physical pixels when it fits", s.scale1x) {
                        s = s.copy(scale1x = it)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Performance & GPU",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = ramText,
                        onValueChange = { t ->
                            val d = t.filter { it.isDigit() }.take(5)
                            ramText = d
                            d.toIntOrNull()?.takeIf { it in 0..32768 }?.let { s = s.copy(ramMb = it) }
                        },
                        label = { Text("Guest RAM Budget (MB, 0 = Auto)", fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    AemuSwitchRow("Hardware GPU Bridge", "Render via host Adreno/Mali OpenGL ES", s.gpu) {
                        s = s.copy(gpu = it)
                    }
                    AemuSwitchRow("Vulkan 1.0 Bridge (64-bit A7+)", "Expose host Vulkan driver to guest (requires GPU bridge)", s.vulkan) {
                        s = s.copy(vulkan = it)
                    }
                    AemuSwitchRow("HWUI Acceleration", "Hardware-accelerated guest UI rendering", s.hwui) {
                        s = s.copy(hwui = it)
                    }
                    AemuSwitchRow("JIT Compiler", "Faster execution (turn off for debugging)", s.jit) {
                        s = s.copy(jit = it)
                    }
                    AemuSwitchRow("Low-RAM Mode", "Report ro.config.low_ram=true to guest", s.lowRam) {
                        s = s.copy(lowRam = it)
                    }
                }
            }
        }

        item {
            Button(
                onClick = { vm.saveAemuSettings(profile.id, imageId, s) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save AEMU Display & Perf", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun AemuNetworkDevicesTab(profile: VmProfile, state: NovaUiState, vm: NovaVmViewModel) {
    val imageId = profile.aemuImageId
    val persisted = state.aemuSettings[imageId] ?: remember(profile.id, imageId) { vm.loadAemuSettings(imageId) }
    var s by remember(profile.id, imageId, persisted) { mutableStateOf(persisted) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Network, Wi-Fi & Mobile Data",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    AemuSwitchRow(
                        "Emulated Wi-Fi",
                        "Expose a connected Wi-Fi network carrying host internet",
                        s.wifi
                    ) { s = s.copy(wifi = it) }
                    if (s.wifi) {
                        OutlinedTextField(
                            value = s.wifiSsid,
                            onValueChange = { s = s.copy(wifiSsid = it) },
                            label = { Text("Wi-Fi SSID", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        AemuSwitchRow(
                            "Wi-Fi Auto-Connect",
                            "Automatically join SSID on boot",
                            s.wifiAutoConnect
                        ) { s = s.copy(wifiAutoConnect = it) }
                    }
                    AemuSwitchRow(
                        "Mobile Data & Radio (RIL)",
                        "Emulate cellular modem / SIM / mobile data (off = Wi-Fi tablet)",
                        s.radio
                    ) { s = s.copy(radio = it) }
                    if (s.radio) {
                        AemuSwitchRow(
                            "Dual SIM (Android 8+)",
                            "Expose two SIM slots to guest telephony",
                            s.dualSim
                        ) { s = s.copy(dualSim = it) }
                    }
                    AemuSwitchRow(
                        "Emulated VPN (/dev/tun)",
                        "Allow VPN apps inside guest to route TCP/UDP/DNS",
                        s.vpn
                    ) { s = s.copy(vpn = it) }
                    AemuSwitchRow(
                        "TLS / HTTP Proxy",
                        "Host network proxy with modern TLS for guest apps",
                        s.netProxy
                    ) { s = s.copy(netProxy = it) }
                    AemuSwitchRow(
                        "ADB over Network",
                        "Expose guest adbd over local TCP on boot",
                        s.adbNet
                    ) { s = s.copy(adbNet = it) }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Boot & System Tweaks",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    AemuSwitchRow(
                        "Disable Watchdog (Android 14+)",
                        "Stop system_server 60s watchdog timer during slow boots",
                        s.disableWatchdog
                    ) { s = s.copy(disableWatchdog = it) }
                    AemuSwitchRow(
                        "Use ART Boot Image",
                        "Enable precompiled ART boot image & dex2oat skip",
                        s.useArtBootImage
                    ) { s = s.copy(useArtBootImage = it) }
                    AemuSwitchRow(
                        "Skip Setup Wizard",
                        "Bypass Google / Android initial setup wizard",
                        s.skipSetupWizard
                    ) { s = s.copy(skipSetupWizard = it) }
                    AemuSwitchRow(
                        "Disable Google Apps",
                        "Prevent GMS / Google apps from starting at boot",
                        s.disableGoogleApps
                    ) { s = s.copy(disableGoogleApps = it) }
                    AemuSwitchRow(
                        "Spoof Project Treble (8.1+)",
                        "Report ro.treble.enabled=true to guest",
                        s.spoofTreble
                    ) { s = s.copy(spoofTreble = it) }
                    AemuSwitchRow(
                        "Spoof System-as-Root (8.1+)",
                        "Report system-as-root mount layout to guest",
                        s.spoofSar
                    ) { s = s.copy(spoofSar = it) }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Root, Sharing & Peripherals",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("Root Method", color = NovaPalette.TextSecondary, fontSize = 12.sp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "none" to "None",
                            "magisk" to "Magisk",
                            "supersu" to "SuperSU",
                            "chainsdd" to "Superuser"
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = s.rootMethod == id,
                                onClick = { s = s.copy(rootMethod = id) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                    AemuSwitchRow(
                        "Host Folder Share",
                        "Sync /storage/emulated/0/AEmulatorPlus with guest",
                        s.folderShare
                    ) { s = s.copy(folderShare = it) }
                    AemuSwitchRow(
                        "Emulated SD Card (Folder)",
                        "Mount /storage/emulated/0/AEmuPlus-SD as a virtual SD card",
                        s.sdSource == "dir"
                    ) { enabled -> s = s.copy(sdSource = if (enabled) "dir" else "") }
                    AemuSwitchRow("Emulated GPS", "Provide virtual GPS HAL (Android 1.0–17)", s.gps) {
                        s = s.copy(gps = it)
                    }
                    AemuSwitchRow("Emulated NFC", "Expose virtual NFC adapter (Android 4.4–13)", s.nfc) {
                        s = s.copy(nfc = it)
                    }
                    AemuSwitchRow("Fingerprint Sensor", "Emulate BiometricPrompt / FingerprintManager", s.fingerprint) {
                        s = s.copy(fingerprint = it)
                    }
                    AemuSwitchRow("Host Camera", "Full camera passthrough (lenses, video, focus, flash)", s.camera) {
                        s = s.copy(camera = it)
                    }
                    AemuSwitchRow("Host Microphone", "Allow guest apps to record from mic", s.microphone) {
                        s = s.copy(microphone = it)
                    }
                    AemuSwitchRow("Emulated Bluetooth", "Virtual Bluetooth adapter & host device bridge", s.bluetoothEmulated) {
                        s = s.copy(bluetoothEmulated = it)
                    }
                    AemuSwitchRow("Motion Sensors", "Accelerometer / gyroscope passthrough", s.motionSensors) {
                        s = s.copy(motionSensors = it)
                    }
                    AemuSwitchRow("Vibration", "Forward guest haptic vibration to phone", s.vibration) {
                        s = s.copy(vibration = it)
                    }
                    AemuSwitchRow("Host Battery Sync", "Mirror phone battery level in guest", s.hostBattery) {
                        s = s.copy(hostBattery = it)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Guest Identity (IMEI / Serial)",
                        color = NovaPalette.Cyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = s.imei,
                        onValueChange = { s = s.copy(imei = it) },
                        label = { Text("IMEI (blank = default)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = s.serial,
                        onValueChange = { s = s.copy(serial = it) },
                        label = { Text("Serial / ro.serialno (blank = default)", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Button(
                onClick = { vm.saveAemuSettings(profile.id, imageId, s) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save AEMU Network & Devices", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
