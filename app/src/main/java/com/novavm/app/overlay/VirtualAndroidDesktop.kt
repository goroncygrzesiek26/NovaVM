package com.novavm.app.overlay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novavm.app.data.VirtualLocationMode
import com.novavm.app.data.VmArchitecture
import com.novavm.app.data.VmProfile
import com.novavm.app.ui.theme.NovaPalette
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Apps available inside the virtual Android desktop.
 *
 * These "apps" are Compose screens rendered directly by NovaVM without relying on a guest image,
 * enabling interactive sandbox desktop demos immediately without waiting for a ROM boot.
 */
enum class VirtualAppId {
    SETTINGS,
    FILES,
    TERMINAL,
    GPS,
    APPS,
    RUNTIME_GUIDE
}

private const val SHARE_PATH = "/mnt/novavm_share"

/** Display names used for desktop icons and app title bars. */
private fun appLabel(id: VirtualAppId): String = when (id) {
    VirtualAppId.SETTINGS -> "Settings"
    VirtualAppId.FILES -> "Files"
    VirtualAppId.TERMINAL -> "Terminal"
    VirtualAppId.GPS -> "Virtual GPS"
    VirtualAppId.APPS -> "Apps"
    VirtualAppId.RUNTIME_GUIDE -> "Runtime"
}

/** Title bar subtitle describing each virtual app. */
private fun appSubtitle(id: VirtualAppId): String = when (id) {
    VirtualAppId.SETTINGS -> "Inspect full virtual device parameters"
    VirtualAppId.FILES -> "$SHARE_PATH · Host shared files"
    VirtualAppId.TERMINAL -> "Android 14 · toybox sh"
    VirtualAppId.GPS -> "NMEA injection · Virtual location"
    VirtualAppId.APPS -> "Staging area for APKs imported from host"
    VirtualAppId.RUNTIME_GUIDE -> "Image-free interactive desktop guide"
}

private fun appIcon(id: VirtualAppId): ImageVector = when (id) {
    VirtualAppId.SETTINGS -> Icons.Filled.Settings
    VirtualAppId.FILES -> Icons.Filled.Folder
    VirtualAppId.TERMINAL -> Icons.Filled.Terminal
    VirtualAppId.GPS -> Icons.Filled.Place
    VirtualAppId.APPS -> Icons.Filled.Apps
    VirtualAppId.RUNTIME_GUIDE -> Icons.Filled.Memory
}

private fun appGradient(id: VirtualAppId): List<Color> = when (id) {
    VirtualAppId.SETTINGS -> listOf(Color(0xFF3B82F6), Color(0xFF6366F1))
    VirtualAppId.FILES -> listOf(Color(0xFFF59E0B), Color(0xFFF97316))
    VirtualAppId.TERMINAL -> listOf(Color(0xFF22C55E), Color(0xFF0E9F6E))
    VirtualAppId.GPS -> listOf(Color(0xFF38BDF8), Color(0xFF0284C7))
    VirtualAppId.APPS -> listOf(Color(0xFFA78BFA), Color(0xFF7C3AED))
    VirtualAppId.RUNTIME_GUIDE -> listOf(Color(0xFFF472B6), Color(0xFFDB2777))
}

/**
 * VMOS Pro-style virtual Android OS desktop.
 *
 * Layer hierarchy: animated gradient wallpaper -> virtual status bar -> desktop
 * (clock card / app icon grid / quick shortcuts) -> embedded virtual app window -> recents overlay.
 *
 * All data is driven by [profile], so the same composable works across any VM instance.
 */
@Composable
fun VirtualAndroidDesktop(
    profile: VmProfile,
    sharedFiles: List<File>,
    stagedApks: List<String>,
    activeApp: VirtualAppId?,
    recentApps: List<VirtualAppId>,
    showRecents: Boolean,
    onOpenApp: (VirtualAppId) -> Unit,
    onCloseApp: () -> Unit,
    onCloseRecents: () -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onToggleGpsJoystick: () -> Unit,
    onSwitchToConsole: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wallShift by rememberInfiniteTransition(label = "virtual-wallpaper").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wall-shift"
    )
    val clockText = rememberClockText()
    val sharedDir = remember(sharedFiles) { sharedFiles.firstOrNull()?.parentFile }

    Box(modifier = modifier.fillMaxSize().background(NovaPalette.Background)) {
        VirtualWallpaper(shift = wallShift)
        Column(modifier = Modifier.fillMaxSize()) {
            VirtualStatusBar(profile = profile, timeText = clockText)
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                DesktopHome(
                    profile = profile,
                    timeText = clockText,
                    onOpenApp = onOpenApp,
                    onOpenHostSettings = onOpenHostSettings,
                    onOpenHostRoms = onOpenHostRoms,
                    onOpenHostTransfer = onOpenHostTransfer,
                    onSwitchToConsole = onSwitchToConsole
                )
                if (activeApp != null) {
                    VirtualAppWindow(
                        app = activeApp,
                        profile = profile,
                        sharedFiles = sharedFiles,
                        stagedApks = stagedApks,
                        sharedDir = sharedDir,
                        onClose = onCloseApp,
                        onOpenHostSettings = onOpenHostSettings,
                        onOpenHostRoms = onOpenHostRoms,
                        onOpenHostTransfer = onOpenHostTransfer,
                        onToggleGpsJoystick = onToggleGpsJoystick,
                        onSwitchToConsole = onSwitchToConsole
                    )
                }
            }
        }
        if (showRecents) {
            RecentsOverlay(
                recentApps = recentApps,
                onOpen = onOpenApp,
                onClose = onCloseRecents
            )
        }
    }
}

// region Wallpaper and Status Bar

@Composable
private fun VirtualWallpaper(shift: Float) {
    val top = lerp(Color(0xFF071420), NovaPalette.CyanSoft, shift)
    val middle = lerp(Color(0xFF0B1A2B), Color(0xFF16233B), shift)
    val bottom = lerp(Color(0xFF0D1117), Color(0xFF060C14), shift)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(top, middle, bottom)))
    ) {
        Box(
            modifier = Modifier
                .size(280.dp)
                .offset(x = (-90).dp, y = (-60).dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            NovaPalette.Cyan.copy(alpha = 0.18f + 0.08f * shift),
                            Color.Transparent
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .size(240.dp)
                .offset(x = 210.dp, y = 120.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            NovaPalette.Violet.copy(alpha = 0.16f + 0.06f * shift),
                            Color.Transparent
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .size(200.dp)
                .offset(x = 40.dp, y = 420.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            NovaPalette.Emerald.copy(alpha = 0.10f + 0.05f * shift),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

@Composable
private fun VirtualStatusBar(profile: VmProfile, timeText: String) {
    val sensors = profile.sensors
    val batteryLevel =
        if (sensors.batteryOverrideEnabled) sensors.batteryLevel.coerceIn(0, 100) else 100
    val charging = sensors.batteryOverrideEnabled && sensors.batteryCharging
    val carrier = profile.extendedIdentity.carrierName.ifBlank { "NovaVM Virtual Network" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x40000000))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = timeText,
            style = MaterialTheme.typography.labelLarge,
            color = NovaPalette.TextPrimary,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = carrier,
            style = MaterialTheme.typography.labelSmall,
            color = NovaPalette.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.weight(1f))
        Icon(
            imageVector = Icons.Filled.Wifi,
            contentDescription = "Wi-Fi connected",
            tint = NovaPalette.TextSecondary,
            modifier = Modifier.size(15.dp)
        )
        if (profile.virtualLocation.enabled) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Filled.Place,
                contentDescription = "Virtual GPS enabled",
                tint = NovaPalette.Cyan,
                modifier = Modifier.size(15.dp)
            )
        }
        if (profile.rootXposed.rootEnabled) {
            Spacer(modifier = Modifier.width(8.dp))
            StatusBadge(text = "Root", color = NovaPalette.Emerald)
        }
        if (profile.gms.enabled) {
            Spacer(modifier = Modifier.width(6.dp))
            StatusBadge(text = "GMS", color = NovaPalette.Violet)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = "$batteryLevel%",
            style = MaterialTheme.typography.labelSmall,
            color = NovaPalette.TextPrimary
        )
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = if (charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryFull,
            contentDescription = if (charging) "Charging" else "Battery",
            tint = if (charging) NovaPalette.Emerald else NovaPalette.TextPrimary,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = color
        )
    }
}

// endregion

// region Desktop

@Composable
private fun DesktopHome(
    profile: VmProfile,
    timeText: String,
    onOpenApp: (VirtualAppId) -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onSwitchToConsole: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        ClockCard(profile = profile, timeText = timeText)
        Spacer(modifier = Modifier.height(18.dp))
        AppGrid(onOpenApp = onOpenApp)
        Spacer(modifier = Modifier.height(16.dp))
        ReadyStrip(onOpenHostRoms = onOpenHostRoms)
        Spacer(modifier = Modifier.height(14.dp))
        HostShortcuts(
            onOpenHostSettings = onOpenHostSettings,
            onOpenHostTransfer = onOpenHostTransfer,
            onSwitchToConsole = onSwitchToConsole,
            onOpenHostRoms = onOpenHostRoms
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(NovaPalette.Border)
            )
        }
    }
}

@Composable
private fun ClockCard(profile: VmProfile, timeText: String) {
    val location = profile.virtualLocation
    val dateText = remember {
        SimpleDateFormat("EEE, MMM d", Locale.US).format(Date())
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0x331E88E5),
                        Color(0x1F0F172A),
                        Color(0x2A22C55E)
                    )
                )
            )
            .border(1.dp, NovaPalette.Cyan.copy(alpha = 0.28f), RoundedCornerShape(24.dp))
            .padding(20.dp)
    ) {
        Text(
            text = timeText,
            style = MaterialTheme.typography.displaySmall.copy(
                fontSize = 46.sp,
                fontWeight = FontWeight.Light
            ),
            color = NovaPalette.TextPrimary
        )
        Text(
            text = dateText,
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.PhoneAndroid,
                contentDescription = null,
                tint = NovaPalette.Cyan,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Spoofed Model · ${profile.deviceSpoof.model}",
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Place,
                contentDescription = null,
                tint = if (location.enabled) NovaPalette.Cyan else NovaPalette.TextMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (location.enabled) {
                    "Virtual Location · ${location.presetName} " +
                        "${formatCoord(location.latitude)}, ${formatCoord(location.longitude)}"
                } else {
                    "Virtual Location · Off (real GPS is not overridden)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = NovaPalette.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AppGrid(onOpenApp: (VirtualAppId) -> Unit) {
    val apps = VirtualAppId.entries
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        apps.chunked(3).forEach { rowApps ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowApps.forEach { app ->
                    AppTile(
                        app = app,
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenApp(app) }
                    )
                }
                repeat(3 - rowApps.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AppTile(app: VirtualAppId, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(appGradient(app)))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(app),
                contentDescription = appLabel(app),
                tint = Color.White,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = appLabel(app),
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ReadyStrip(onOpenHostRoms: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NovaPalette.Surface.copy(alpha = 0.72f))
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(NovaPalette.Emerald)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "Sandbox Desktop · Ready",
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.weight(1f))
        PillButton(text = "Import QEMU/ROM", onClick = onOpenHostRoms)
    }
}

@Composable
private fun HostShortcuts(
    onOpenHostSettings: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onSwitchToConsole: () -> Unit,
    onOpenHostRoms: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ShortcutItem(
            icon = Icons.Filled.Settings,
            label = "Settings",
            modifier = Modifier.weight(1f),
            onClick = onOpenHostSettings
        )
        ShortcutItem(
            icon = Icons.Filled.Storage,
            label = "Transfer",
            modifier = Modifier.weight(1f),
            onClick = onOpenHostTransfer
        )
        ShortcutItem(
            icon = Icons.Filled.Speed,
            label = "Console",
            modifier = Modifier.weight(1f),
            onClick = onSwitchToConsole
        )
        ShortcutItem(
            icon = Icons.Filled.Refresh,
            label = "ROMs",
            modifier = Modifier.weight(1f),
            onClick = onOpenHostRoms
        )
    }
}

@Composable
private fun ShortcutItem(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.Surface.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = NovaPalette.TextSecondary,
            modifier = Modifier.size(17.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = NovaPalette.TextMuted,
            maxLines = 1
        )
    }
}

// endregion

// region Embedded Virtual App Window

@Composable
private fun VirtualAppWindow(
    app: VirtualAppId,
    profile: VmProfile,
    sharedFiles: List<File>,
    stagedApks: List<String>,
    sharedDir: File?,
    onClose: () -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onOpenHostTransfer: () -> Unit,
    onToggleGpsJoystick: () -> Unit,
    onSwitchToConsole: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaPalette.Background.copy(alpha = 0.97f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NovaPalette.Surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(appGradient(app))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(app),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = appLabel(app),
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaPalette.TextPrimary
                )
                Text(
                    text = appSubtitle(app),
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to virtual desktop",
                    tint = NovaPalette.TextSecondary
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (app) {
                VirtualAppId.SETTINGS -> SettingsAppContent(
                    profile = profile,
                    onOpenHostSettings = onOpenHostSettings
                )
                VirtualAppId.FILES -> FilesAppContent(
                    sharedFiles = sharedFiles,
                    onOpenHostTransfer = onOpenHostTransfer
                )
                VirtualAppId.TERMINAL -> TerminalAppContent(
                    profile = profile,
                    sharedDir = sharedDir
                )
                VirtualAppId.GPS -> GpsAppContent(
                    profile = profile,
                    onToggleGpsJoystick = onToggleGpsJoystick,
                    onOpenMapPicker = onOpenHostSettings
                )
                VirtualAppId.APPS -> AppsAppContent(
                    stagedApks = stagedApks,
                    onOpenHostTransfer = onOpenHostTransfer
                )
                VirtualAppId.RUNTIME_GUIDE -> RuntimeGuideContent(
                    onOpenHostRoms = onOpenHostRoms,
                    onSwitchToConsole = onSwitchToConsole
                )
            }
        }
    }
}

@Composable
private fun SettingsAppContent(profile: VmProfile, onOpenHostSettings: () -> Unit) {
    val spoof = profile.deviceSpoof
    val identity = profile.extendedIdentity
    val hardware = profile.hardware
    val archLabel = if (profile.architecture == VmArchitecture.ARM64) "ARM64 (aarch64)" else "x86_64"
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        SectionTitle(text = "Virtual Device Profile")
        InfoRow(label = "Model", value = spoof.model)
        InfoRow(label = "Preset", value = spoof.presetName)
        InfoRow(label = "Brand / Mfr", value = "${spoof.brand} / ${spoof.manufacturer}")
        InfoRow(label = "Codename", value = "${spoof.device} · ${spoof.board}")
        InfoRow(label = "IMEI", value = spoof.imei.ifBlank { "Not generated" })
        InfoRow(label = "Android ID", value = spoof.androidId.ifBlank { "Not generated" })
        InfoRow(label = "IMSI", value = identity.imsi.ifBlank { "Not generated" })
        InfoRow(label = "ICCID", value = identity.iccid.ifBlank { "Not generated" })
        InfoRow(
            label = "Carrier",
            value = identity.carrierName.ifBlank { "Not configured" } +
                if (identity.mccMnc.isBlank()) "" else " (${identity.mccMnc})"
        )
        InfoRow(label = "Wi-Fi MAC", value = spoof.wifiMac.ifBlank { "Not generated" })
        InfoRow(label = "Serial", value = identity.serialNumber.ifBlank { "Not generated" })

        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "Virtual Hardware")
        InfoRow(label = "CPU", value = "$archLabel · ${hardware.cpuCores} cores")
        InfoRow(label = "RAM", value = "${hardware.ramMb} MB")
        InfoRow(label = "Disk", value = "${hardware.diskSizeGb} GB")
        InfoRow(label = "Resolution", value = "${hardware.width} × ${hardware.height}")
        InfoRow(label = "DPI", value = hardware.dpi.toString())
        InfoRow(label = "Target FPS", value = "${hardware.targetFps} FPS")
        InfoRow(label = "GPU Mode", value = hardware.gpuMode.name)

        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "Environment & Sensors")
        InfoRow(label = "Root", value = if (profile.rootXposed.rootEnabled) "Enabled" else "Disabled")
        InfoRow(label = "Xposed", value = if (profile.rootXposed.xposedEnabled) "Enabled" else "Disabled")
        InfoRow(
            label = "SELinux",
            value = if (profile.rootXposed.selinuxPermissive) "permissive" else "enforcing"
        )
        InfoRow(label = "GMS / MicroG", value = if (profile.gms.enabled) "Enabled" else "Disabled")
        InfoRow(
            label = "Battery",
            value = if (profile.sensors.batteryOverrideEnabled) {
                "${profile.sensors.batteryLevel}% · " +
                    if (profile.sensors.batteryCharging) "Charging" else "Not charging"
            } else {
                "Follow host"
            }
        )
        InfoRow(
            label = "Camera / Mic",
            value = (if (profile.sensors.virtualCameraEnabled) "Virtual Camera" else "Camera Off") + " · " +
                if (profile.sensors.virtualMicEnabled) "Virtual Mic" else "Mic Off"
        )
        InfoRow(
            label = "Step Counter",
            value = if (profile.sensors.stepCounterEnabled) {
                "${profile.sensors.dailySteps} steps/day"
            } else {
                "Disabled"
            }
        )
        InfoRow(label = "Fingerprint", value = spoof.buildFingerprint, monospace = true)

        Spacer(modifier = Modifier.height(18.dp))
        PrimaryButton(
            text = "Open Host Advanced Settings",
            icon = Icons.Filled.Settings,
            onClick = onOpenHostSettings
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun FilesAppContent(sharedFiles: List<File>, onOpenHostTransfer: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Shared Folder · ${sharedFiles.size} file(s)",
                style = MaterialTheme.typography.labelMedium,
                color = NovaPalette.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            PillButton(text = "File Transfer", onClick = onOpenHostTransfer)
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (sharedFiles.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Folder,
                title = "Shared folder is empty",
                description = "Use Host File Transfer to push photos, documents, or APKs to $SHARE_PATH.",
                actionText = "Open File Transfer",
                onAction = onOpenHostTransfer
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(sharedFiles) { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NovaPalette.Surface.copy(alpha = 0.8f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (file.isDirectory) Icons.Filled.Folder else Icons.Filled.Info,
                            contentDescription = null,
                            tint = NovaPalette.Amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = NovaPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (file.isDirectory) "Folder" else humanSize(file.length()),
                            style = MaterialTheme.typography.labelSmall,
                            color = NovaPalette.TextMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalAppContent(profile: VmProfile, sharedDir: File?) {
    val lines = remember {
        mutableStateListOf(
            "NovaVM Virtual Terminal · Android 14 (API 34)",
            "Type help to list built-in commands, or tap a quick chip below."
        )
    }
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }

    val submit: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
            lines += "novavm:/ $trimmed"
            val output = VirtualShellInterpreter.execute(trimmed, profile, sharedDir)
            when {
                output == VirtualShellInterpreter.CLEAR_SENTINEL -> lines.clear()
                output.isNotEmpty() -> output.split("\n").forEach { lines += it }
            }
        }
    }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF060B12))
                .border(1.dp, NovaPalette.Border, RoundedCornerShape(14.dp))
                .padding(12.dp)
        ) {
            items(lines) { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    ),
                    color = if (line.startsWith("novavm:/")) {
                        NovaPalette.Cyan
                    } else {
                        NovaPalette.TextPrimary
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("uname -a", "id", "getprop", "ls", "gps", "battery", "help").forEach { chip ->
                CommandChip(label = chip, onClick = { submit(chip) })
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = {
                Text(
                    text = "Enter command, e.g. getprop ro.product.model",
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted
                )
            },
            textStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                color = NovaPalette.TextPrimary
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    submit(input)
                    input = ""
                }
            ),
            trailingIcon = {
                IconButton(
                    onClick = {
                        submit(input)
                        input = ""
                    }
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "Run",
                        tint = NovaPalette.Cyan
                    )
                }
            }
        )
    }
}

@Composable
private fun CommandChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(NovaPalette.SurfaceMuted)
            .border(1.dp, NovaPalette.Border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = NovaPalette.TextSecondary
        )
    }
}

@Composable
private fun GpsAppContent(
    profile: VmProfile,
    onToggleGpsJoystick: () -> Unit,
    onOpenMapPicker: () -> Unit
) {
    val location = profile.virtualLocation
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (location.enabled) {
                        NovaPalette.Cyan.copy(alpha = 0.10f)
                    } else {
                        NovaPalette.Surface.copy(alpha = 0.8f)
                    }
                )
                .border(
                    1.dp,
                    if (location.enabled) NovaPalette.Cyan.copy(alpha = 0.4f) else NovaPalette.Border,
                    RoundedCornerShape(16.dp)
                )
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Place,
                contentDescription = null,
                tint = if (location.enabled) NovaPalette.Cyan else NovaPalette.TextMuted
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = if (location.enabled) "Virtual GPS Active" else "Virtual GPS Off",
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaPalette.TextPrimary
                )
                Text(
                    text = if (location.enabled) {
                        "Injecting NMEA and persist.novavm.gps.* into guest"
                    } else {
                        "Enable to report these coordinates to the guest"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = NovaPalette.TextMuted
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "Current Location")
        InfoRow(label = "City", value = location.presetName.ifBlank { "Unnamed point" })
        InfoRow(label = "Latitude", value = formatCoord(location.latitude))
        InfoRow(label = "Longitude", value = formatCoord(location.longitude))
        InfoRow(label = "Altitude", value = "${trimFloat(location.altitude, 1)} m")
        InfoRow(label = "Speed", value = "${trimFloat(location.speedMps.toDouble(), 2)} m/s")
        InfoRow(label = "Bearing", value = "${trimFloat(location.bearingDegrees.toDouble(), 1)}°")
        InfoRow(label = "Accuracy", value = "±${trimFloat(location.accuracyMeters.toDouble(), 1)} m")
        InfoRow(label = "Mode", value = locationModeLabel(location.mode))
        InfoRow(label = "Waypoints", value = "${location.routeWaypoints.size}")
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(
                text = "GPS Joystick",
                icon = Icons.Filled.PlayArrow,
                modifier = Modifier.weight(1f),
                onClick = onToggleGpsJoystick
            )
            SecondaryButton(
                text = "Pick on Map",
                icon = Icons.Filled.Place,
                modifier = Modifier.weight(1f),
                onClick = onOpenMapPicker
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun AppsAppContent(stagedApks: List<String>, onOpenHostTransfer: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "${stagedApks.size} staged APK(s)",
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (stagedApks.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Apps,
                title = "No host apps imported yet",
                description = "Use Import Host Apps or Push APK to stage apps into the sandbox; they will appear here.",
                actionText = "Import Host Apps",
                onAction = onOpenHostTransfer
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(stagedApks) { apk ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NovaPalette.Surface.copy(alpha = 0.8f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Brush.linearGradient(appGradient(VirtualAppId.APPS))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = apkName(apk),
                                style = MaterialTheme.typography.bodySmall,
                                color = NovaPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Staged · Pending installation in guest",
                                style = MaterialTheme.typography.labelSmall,
                                color = NovaPalette.TextMuted
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Staged",
                            tint = NovaPalette.Emerald,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            PrimaryButton(
                text = "Import More Host Apps",
                icon = Icons.Filled.Add,
                onClick = onOpenHostTransfer
            )
        }
    }
}

@Composable
private fun RuntimeGuideContent(onOpenHostRoms: () -> Unit, onSwitchToConsole: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(NovaPalette.Emerald.copy(alpha = 0.10f))
                .border(1.dp, NovaPalette.Emerald.copy(alpha = 0.32f), RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "Active: Image-Free Interactive Virtual Desktop",
                    style = MaterialTheme.typography.titleSmall,
                    color = NovaPalette.Emerald
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "This desktop is rendered directly by NovaVM, allowing you to test device spoofing, " +
                        "virtual GPS, shared files, and terminal interaction instantly without downloading any ROM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NovaPalette.TextSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        SectionTitle(text = "Want a Full Guest OS?")
        Text(
            text = "To run a full Linux / Android-x86 kernel guest (a real QEMU VM capable of installing APKs, " +
                "running native binaries, and ADB debugging), open the ROM Library to import QEMU binaries and a ROM image, " +
                "then switch to the live display from Boot Console after starting.",
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))
        GuideBullet("1. Download the matching QEMU binary and ROM in the ROM Library (aarch64 / x86_64 auto-matched).")
        GuideBullet("2. Return to the VM details page and tap Start, then wait for kernel and Android boot.")
        GuideBullet("3. Monitor boot logs in real time in Boot Console; follow prompts if any image is missing.")
        GuideBullet("4. Once booted, device spoofing, virtual GPS, and Root settings are automatically injected into the guest.")
        Spacer(modifier = Modifier.height(18.dp))
        PrimaryButton(
            text = "Open ROM Library (QEMU & ROMs)",
            icon = Icons.Filled.Storage,
            onClick = onOpenHostRoms
        )
        Spacer(modifier = Modifier.height(10.dp))
        SecondaryButton(
            text = "View Boot Console Logs",
            icon = Icons.Filled.Terminal,
            onClick = onSwitchToConsole
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun GuideBullet(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(NovaPalette.Cyan)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextSecondary
        )
    }
}

// endregion

// region Recent Apps Overlay

@Composable
private fun RecentsOverlay(
    recentApps: List<VirtualAppId>,
    onOpen: (VirtualAppId) -> Unit,
    onClose: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6050A12))
            .clickable(onClick = onClose)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Recent Apps",
                    style = MaterialTheme.typography.titleMedium,
                    color = NovaPalette.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(NovaPalette.Coral.copy(alpha = 0.14f))
                        .clickable(onClick = onClose)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Clear recent apps",
                        tint = NovaPalette.Coral,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaPalette.Coral
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            if (recentApps.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No recent apps",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NovaPalette.TextMuted
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(recentApps.distinct()) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(NovaPalette.Surface)
                                .border(1.dp, NovaPalette.Border, RoundedCornerShape(16.dp))
                                .clickable { onOpen(app) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Brush.linearGradient(appGradient(app))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = appIcon(app),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = appLabel(app),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = NovaPalette.TextPrimary
                                )
                                Text(
                                    text = appSubtitle(app),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NovaPalette.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "Switch",
                                style = MaterialTheme.typography.labelSmall,
                                color = NovaPalette.Cyan
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(NovaPalette.Border)
                )
            }
        }
    }
}

// endregion

// region Common Components

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = NovaPalette.Cyan,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun InfoRow(label: String, value: String, monospace: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = NovaPalette.TextMuted,
            modifier = Modifier.width(96.dp)
        )
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            } else {
                MaterialTheme.typography.bodySmall
            },
            color = NovaPalette.TextPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    actionText: String,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(NovaPalette.SurfaceMuted),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = NovaPalette.TextMuted,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = NovaPalette.TextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = NovaPalette.TextMuted,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        PrimaryButton(text = actionText, icon = Icons.Filled.Add, onClick = onAction)
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(NovaPalette.Cyan.copy(alpha = 0.14f))
            .border(1.dp, NovaPalette.Cyan.copy(alpha = 0.45f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = NovaPalette.Cyan,
            maxLines = 1
        )
    }
}

@Composable
private fun PrimaryButton(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(NovaPalette.Cyan, NovaPalette.CyanDark)))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFF04121C),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFF04121C),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SecondaryButton(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.SurfaceMuted)
            .border(1.dp, NovaPalette.Border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = NovaPalette.TextSecondary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = NovaPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// endregion

// region Utility Functions

@Composable
private fun rememberClockText(): String {
    var text by remember { mutableStateOf(clockText()) }
    LaunchedEffect(Unit) {
        while (true) {
            text = clockText()
            delay(1_000L)
        }
    }
    return text
}

private fun clockText(): String =
    SimpleDateFormat("HH:mm", Locale.US).format(Date())

private fun formatCoord(value: Double): String =
    String.format(Locale.US, "%.6f", value)

private fun trimFloat(value: Double, digits: Int): String =
    String.format(Locale.US, "%.${digits}f", value)

private fun locationModeLabel(mode: VirtualLocationMode): String = when (mode) {
    VirtualLocationMode.STATIC -> "Static (STATIC)"
    VirtualLocationMode.ROUTE_WALK -> "Route Walk (ROUTE_WALK)"
    VirtualLocationMode.JOYSTICK -> "Joystick (JOYSTICK)"
}

private fun apkName(apk: String): String =
    apk.substringAfterLast('/').ifBlank { apk }

private fun humanSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L ->
        String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

// endregion
