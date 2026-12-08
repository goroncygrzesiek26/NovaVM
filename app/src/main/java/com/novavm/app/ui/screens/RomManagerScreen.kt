package com.novavm.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novavm.app.data.DownloadStatus
import com.novavm.app.data.ImportedRom
import com.novavm.app.data.RomCatalogItem
import com.novavm.app.data.RomDownloadState
import com.novavm.app.data.RomDownloader
import com.novavm.app.data.VmArchitecture
import com.novavm.app.engine.AemuImageSummary
import com.novavm.app.engine.DiskImageInfo
import com.novavm.app.engine.LocalFirmwareCandidate
import com.novavm.app.engine.RuntimeCatalog
import com.novavm.app.engine.RuntimePackageItem
import com.novavm.app.engine.RuntimeSetupManager
import com.novavm.app.engine.RuntimeStatus
import com.novavm.app.engine.VmTelemetryMonitor
import kotlinx.coroutines.delay
import com.novavm.app.ui.NovaUiState
import com.novavm.app.ui.NovaVmViewModel
import com.novavm.app.ui.components.NovaTag
import com.novavm.app.ui.components.SectionTitle
import com.novavm.app.ui.components.formatBytes
import com.novavm.app.ui.theme.NovaPalette

/** Fixed order of category filter chips (first item means "All"). */
private val CATEGORY_FILTERS = listOf("All", "Android", "Lightweight Linux", "Dev & Security")

/** Architecture filter chips (first item means "All"). */
private val ARCHITECTURE_FILTERS = listOf("All Arch", "ARM64", "x86_64")

@Composable
fun RomManagerScreen(
    state: NovaUiState,
    vm: NovaVmViewModel
) {
    var pendingArch by remember { mutableStateOf<VmArchitecture?>(null) }
    var showArchDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ImportedRom?>(null) }
    // "Import QEMU Binary" picks the target filename before launching SAF; keep both
    // states separate so the filename is not lost alongside the URI on recreation.
    var pendingBinaryName by remember { mutableStateOf<String?>(null) }
    var showBinaryDialog by remember { mutableStateOf(false) }

    // Catalog filter state: search query + category + architecture.
    var searchQuery by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf(CATEGORY_FILTERS.first()) }
    var archFilter by remember { mutableStateOf(ARCHITECTURE_FILTERS.first()) }
    var showTermuxGuide by remember { mutableStateOf(false) }
    var showFastLocalDialog by remember { mutableStateOf(false) }
    var showCloneHostDialog by remember { mutableStateOf(false) }
    var resetTarget by remember { mutableStateOf<AemuImageSummary?>(null) }

    val runtimeStatus by vm.runtimeStatus.collectAsState()
    val downloads by vm.romDownloads.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    LaunchedEffect(Unit) { vm.refreshRuntimeStatus() }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        // `pendingArch` lives in composition state, so it is dropped when the
        // activity is recreated while the SAF picker is on screen. Falling back
        // to ARM64 keeps the chosen file from being silently ignored.
        val arch = pendingArch ?: VmArchitecture.ARM64
        pendingArch = null
        if (uri != null) vm.importRom(uri, arch)
    }

    val aemuPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) vm.importAemuImages(uris)
    }

    val runtimeZipPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importRuntimeZip(uri)
    }

    val runtimeBinaryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingBinaryName
        pendingBinaryName = null
        if (uri != null && target != null) vm.importQemuBinary(uri, target)
    }

    val visibleCatalog = filterCatalog(state.romCatalog, searchQuery, categoryFilter, archFilter)
    val runtimeInstalled = downloads.values.count { it.status == DownloadStatus.COMPLETED }
    val anyRuntimeDownloading = downloads.values.any { it.status == DownloadStatus.DOWNLOADING }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaPalette.Background),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "ROM Library",
                    color = NovaPalette.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "// Android Rootfs (AEMU) · .qcow2 / .img / .iso · QEMU Runtime & Catalog",
                    color = NovaPalette.TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        item {
            AemuRootfsSection(
                images = state.aemuImages,
                importProgress = state.aemuImportProgress,
                importStage = state.aemuImportStage,
                importStartedAtMs = state.aemuImportStartedAtMs,
                onFastLocalClick = {
                    vm.scanLocalFirmwareFiles()
                    showFastLocalDialog = true
                },
                onImportClick = { aemuPicker.launch(arrayOf("*/*")) },
                onCloneHostClick = {
                    vm.resetHostCloneState()
                    showCloneHostDialog = true
                },
                onCancelImport = { vm.cancelAemuImport() },
                onCreateVm = { img -> vm.createVmFromAemuImage(img) },
                onResetData = { img -> resetTarget = img },
                onCloneImage = { img -> vm.cloneAemuImage(img.id) },
                onDelete = { img -> vm.deleteAemuImage(img.id) }
            )
        }

        // ------------------------------------------------ QEMU runtime & firmware
        item {
            SectionTitle(
                title = "QEMU Runtime & Firmware",
                subtitle = "Install UEFI firmware and QEMU binaries so newly created VMs can boot"
            )
        }

        item {
            RuntimeEnvironmentCard(
                status = runtimeStatus,
                downloads = downloads,
                busy = state.loading,
                termuxGuideVisible = showTermuxGuide,
                onToggleTermuxGuide = { showTermuxGuide = !showTermuxGuide },
                onCopyTermuxGuide = {
                    clipboard.setText(AnnotatedString(RuntimeCatalog.termuxInstallGuide))
                },
                onScanLocal = { vm.scanAndImportLocalRuntime() },
                onDownload = { vm.downloadRuntimePackage(it) },
                onCancelDownload = { vm.cancelRomDownload(it.id) },
                onImportZip = {
                    runtimeZipPicker.launch(arrayOf("application/zip", "application/octet-stream"))
                },
                onImportBinary = { showBinaryDialog = true }
            )
        }

        item {
            Button(
                onClick = { showArchDialog = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import Local Image (SAF)", fontWeight = FontWeight.SemiBold)
            }
        }

        // ------------------------------------------------------ imported local ROMs
        item {
            SectionTitle(
                title = "Local Images",
                subtitle = "${state.importedRoms.size} file(s) · Stored in private sandbox"
            )
        }

        if (state.importedRoms.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("No Images Imported", color = NovaPalette.TextPrimary, fontSize = 14.sp)
                        Text(
                            "Supports Android-x86, AOSP GSI, and Linux cloud images. You can also create an empty-disk VM " +
                                "or download from the catalog below, then create a VM in one tap.",
                            color = NovaPalette.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        } else {
            items(state.importedRoms, key = { it.id }) { rom ->
                RomRow(
                    rom = rom,
                    probe = state.probeOf(rom.id),
                    onCreateVm = { vm.createVmFromRom(rom) },
                    onDelete = { deleteTarget = rom }
                )
            }
        }

        // ---------------------------------------------------- open-source ROM catalog
        item {
            SectionTitle(
                title = "Open-Source ROM Catalog",
                subtitle = "${state.romCatalog.size} direct-download images · Official releases · Resumable"
            )
        }

        item {
            CatalogFilterBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                category = categoryFilter,
                onCategoryChange = { categoryFilter = it },
                architecture = archFilter,
                onArchitectureChange = { archFilter = it }
            )
        }

        item {
            Text(
                text = "${visibleCatalog.size} image(s) · $runtimeInstalled completed download(s)" +
                    if (anyRuntimeDownloading) " · Download in progress" else "",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        if (visibleCatalog.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("No Matching Images", color = NovaPalette.TextPrimary, fontSize = 14.sp)
                        Text(
                            "Try clearing the search query or resetting category / architecture filters to \"All\".",
                            color = NovaPalette.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        } else {
            items(visibleCatalog, key = { it.id }) { item ->
                CatalogCard(
                    item = item,
                    download = downloads[item.id],
                    onStartDownload = { vm.startRomDownload(item) },
                    onCancelDownload = { vm.cancelRomDownload(item.id) }
                )
            }
        }
    }

    if (showArchDialog) {
        AlertDialog(
            onDismissRequest = { showArchDialog = false },
            title = { Text("Select Image Architecture") },
            text = { Text("Choose the guest architecture matching this image; QEMU arguments will be generated accordingly.") },
            confirmButton = {
                TextButton(onClick = {
                    showArchDialog = false
                    pendingArch = VmArchitecture.ARM64
                    picker.launch(arrayOf("*/*"))
                }) { Text("ARM64", color = NovaPalette.Cyan) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showArchDialog = false
                    pendingArch = VmArchitecture.X86_64
                    picker.launch(arrayOf("*/*"))
                }) { Text("X86_64", color = NovaPalette.Violet) }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }

    if (showBinaryDialog) {
        AlertDialog(
            onDismissRequest = { showBinaryDialog = false },
            title = { Text("Select Runtime File to Import") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "QEMU binaries must be valid ELF executables; imported files are placed in runtime/bin " +
                            "with executable permissions set automatically.",
                        color = NovaPalette.TextMuted,
                        fontSize = 11.sp
                    )
                    RuntimeSetupManager.ALLOWED_NAMES.sorted().forEach { name ->
                        TextButton(onClick = {
                            showBinaryDialog = false
                            pendingBinaryName = name
                            runtimeBinaryPicker.launch(arrayOf("*/*"))
                        }) {
                            Text(
                                text = name,
                                color = if (name in RuntimeSetupManager.EXECUTABLE_NAMES) {
                                    NovaPalette.Cyan
                                } else {
                                    NovaPalette.Violet
                                },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBinaryDialog = false }) { Text("Cancel") }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }

    if (showFastLocalDialog) {
        val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        FastLocalFirmwareDialog(
            files = state.localFirmwareFiles,
            hasAllFilesAccess = hasAllFiles,
            onGrantAllFilesAccess = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    }
                }
            },
            onRefresh = { vm.scanLocalFirmwareFiles() },
            onImportSelected = { chosen ->
                showFastLocalDialog = false
                vm.importAemuLocalFiles(chosen)
            },
            onDismiss = { showFastLocalDialog = false }
        )
    }

    if (showCloneHostDialog) {
        CloneHostSystemDialog(
            vm = vm,
            onCreateVm = { img -> vm.createVmFromAemuImage(img) },
            onDismiss = { showCloneHostDialog = false }
        )
    }

    resetTarget?.let { img ->
        AlertDialog(
            onDismissRequest = { resetTarget = null },
            title = { Text("Factory Reset ${img.name}?") },
            text = {
                Text("This wipes /data inside this image (apps, accounts, settings) while keeping /system and /vendor intact so you don't have to re-unpack the ROM archive.")
            },
            confirmButton = {
                TextButton(onClick = {
                    resetTarget = null
                    vm.factoryResetAemuImage(img.id)
                }) { Text("Reset /data", color = NovaPalette.Amber) }
            },
            dismissButton = {
                TextButton(onClick = { resetTarget = null }) { Text("Cancel") }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }

    deleteTarget?.let { rom ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete image ${rom.displayName}?") },
            text = { Text("This deletes the file from the private ROM directory. VMs referencing it will need to pick another image.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteRom(rom.id)
                    deleteTarget = null
                }) { Text("Delete", color = NovaPalette.Coral) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
            containerColor = NovaPalette.SurfaceElevated
        )
    }
}

// ------------------------------------------------------------ runtime environment card

@Composable
private fun RuntimeEnvironmentCard(
    status: RuntimeStatus,
    downloads: Map<String, RomDownloadState>,
    busy: Boolean,
    termuxGuideVisible: Boolean,
    onToggleTermuxGuide: () -> Unit,
    onCopyTermuxGuide: () -> Unit,
    onScanLocal: () -> Unit,
    onDownload: (RuntimePackageItem) -> Unit,
    onCancelDownload: (RuntimePackageItem) -> Unit,
    onImportZip: () -> Unit,
    onImportBinary: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = NovaPalette.Cyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "QEMU Runtime Environment",
                    color = NovaPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                NovaTag(
                    text = if (status.isReady) "Ready" else "Setup Needed",
                    color = if (status.isReady) NovaPalette.Emerald else NovaPalette.Amber
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RuntimePill("qemu-system-aarch64", status.qemuAarch64Path)
                RuntimePill("qemu-system-x86_64", status.qemuX86_64Path)
                RuntimePill("qemu-img", status.qemuImgPath)
                RuntimePill("UEFI Firmware", status.uefiArm64Path)
            }

            Text(
                text = "Runtime size ${VmTelemetryMonitor.formatBytes(status.totalRuntimeBytes)} · " +
                    "Stored in private runtime/bin & runtime/firmware",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )

            // ------------------------------------------------ online download list
            Text(
                text = "Download Runtime / UEFI Firmware",
                color = NovaPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 2.dp)
            )
            Text(
                text = "Direct from official release sources; auto-installed with executable permissions.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )

            RuntimeCatalog.items.forEach { item ->
                RuntimePackageRow(
                    item = item,
                    download = downloads[item.id],
                    onDownload = { onDownload(item) },
                    onCancel = { onCancelDownload(item) }
                )
            }

            // ------------------------------------------------ scan / Termux guide
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onScanLocal,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        tint = NovaPalette.Emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (busy) "Scanning…" else "Scan Local QEMU",
                        color = NovaPalette.Emerald,
                        fontSize = 11.sp
                    )
                }
                OutlinedButton(
                    onClick = onToggleTermuxGuide,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Terminal,
                        contentDescription = null,
                        tint = NovaPalette.Violet,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (termuxGuideVisible) "Hide Termux Guide" else "Termux Commands",
                        color = NovaPalette.Violet,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (termuxGuideVisible) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = NovaPalette.Violet,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (termuxGuideVisible) {
                TermuxGuideCard(onCopy = onCopyTermuxGuide)
            }

            Button(
                onClick = onImportZip,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NovaPalette.Cyan,
                    contentColor = Color(0xFF04121C)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import Runtime Archive (.zip)", fontSize = 12.sp)
            }

            OutlinedButton(
                onClick = onImportBinary,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    Icons.Default.Upload,
                    contentDescription = null,
                    tint = NovaPalette.Violet,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Import QEMU Binary", color = NovaPalette.Violet, fontSize = 12.sp)
            }

            Text(
                text = "Tip: Place qemu-system-aarch64 / qemu-system-x86_64 / qemu-img and " +
                    "${RuntimeSetupManager.UEFI_AARCH64} anywhere inside a .zip archive; other files are ignored.",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp
            )
        }
    }
}

/** A downloadable item in the runtime catalog: details + progress bar + download / cancel. */
@Composable
private fun RuntimePackageRow(
    item: RuntimePackageItem,
    download: RomDownloadState?,
    onDownload: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.SurfaceMuted.copy(alpha = 0.35f))
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.name,
                color = NovaPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            NovaTag(item.approxSizeLabel, NovaPalette.TextMuted)
        }
        Text(
            text = "${RuntimeCatalog.kindLabel(item.kind)} · ${item.version}",
            color = NovaPalette.TextMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(top = 3.dp)
        )
        Text(
            text = item.description,
            color = NovaPalette.TextSecondary,
            fontSize = 11.sp,
            maxLines = 3,
            modifier = Modifier.padding(top = 5.dp)
        )
        DownloadControl(
            download = download,
            startLabel = "Download",
            onStartDownload = onDownload,
            onCancelDownload = onCancel,
            browserUrl = item.downloadUrl
        )
    }
}

/** Collapsible "Termux Commands" guide with one-tap copy button. */
@Composable
private fun TermuxGuideCard(onCopy: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NovaPalette.SurfaceElevated)
            .border(1.dp, NovaPalette.Violet.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Get QEMU Binaries via Termux",
                color = NovaPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCopy) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = null,
                    tint = NovaPalette.Violet,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("Copy", color = NovaPalette.Violet, fontSize = 11.sp)
            }
        }
        Text(
            text = RuntimeCatalog.termuxInstallGuide,
            color = NovaPalette.TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = "Paste and run in Termux, then return here and tap \"Scan Local QEMU\" to import.",
            color = NovaPalette.TextMuted,
            fontSize = 9.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun RuntimePill(name: String, path: String?) {
    val ready = !path.isNullOrBlank()
    val accent = if (ready) NovaPalette.Emerald else NovaPalette.TextMuted
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(NovaPalette.SurfaceMuted.copy(alpha = 0.45f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        Text(
            text = name,
            color = if (ready) NovaPalette.Cyan else NovaPalette.TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
        Text(
            text = if (ready) "Ready" else "Missing",
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// ------------------------------------------------------------------- local images

@Composable
private fun RomRow(
    rom: ImportedRom,
    probe: DiskImageInfo?,
    onCreateVm: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(NovaPalette.CyanSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderZip,
                        contentDescription = null,
                        tint = NovaPalette.Cyan,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = rom.displayName,
                        color = NovaPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Text(
                        text = rom.fileName,
                        color = NovaPalette.TextMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NovaTag(
                            text = (probe?.format ?: rom.format).uppercase(),
                            color = if (probe?.isQcow2 == true) NovaPalette.Cyan else NovaPalette.TextSecondary
                        )
                        NovaTag(rom.architecture.name, NovaPalette.Violet)
                        Text(
                            text = formatBytes(
                                if ((probe?.actualSizeBytes ?: 0L) > 0) {
                                    probe!!.actualSizeBytes
                                } else {
                                    rom.sizeBytes
                                }
                            ),
                            color = NovaPalette.TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (probe != null && probe.isQcow2) {
                        Text(
                            text = "qcow2 v${probe.version} · Virtual size ${formatBytes(probe.virtualSizeBytes)}",
                            color = NovaPalette.TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete image",
                        tint = NovaPalette.Coral,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            OutlinedButton(
                onClick = onCreateVm,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = NovaPalette.Emerald,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Quick Create VM", color = NovaPalette.Emerald, fontSize = 12.sp)
            }
        }
    }
}

// ----------------------------------------------------------------- catalog filter bar

@Composable
private fun CatalogFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    category: String,
    onCategoryChange: (String) -> Unit,
    architecture: String,
    onArchitectureChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            label = { Text("Search name / description / tags", fontSize = 11.sp) },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = NovaPalette.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CATEGORY_FILTERS.forEach { option ->
                NovaChip(
                    label = option,
                    selected = option == category,
                    accent = NovaPalette.Cyan,
                    onClick = { onCategoryChange(option) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ARCHITECTURE_FILTERS.forEach { option ->
                NovaChip(
                    label = option,
                    selected = option == architecture,
                    accent = NovaPalette.Violet,
                    onClick = { onArchitectureChange(option) }
                )
            }
        }
    }
}

/** Reusable filter chip styled to match the Nova palette. */
@Composable
private fun NovaChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val color = if (selected) accent else NovaPalette.TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) {
                    accent.copy(alpha = 0.18f)
                } else {
                    NovaPalette.SurfaceMuted.copy(alpha = 0.5f)
                }
            )
            .border(1.dp, color.copy(alpha = if (selected) 0.6f else 0.25f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

// ------------------------------------------------------------------- catalog card

@Composable
private fun CatalogCard(
    item: RomCatalogItem,
    download: RomDownloadState?,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    tint = NovaPalette.Cyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.name,
                    color = NovaPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                NovaTag(item.architecture.name, NovaPalette.Violet)
            }

            Text(
                text = "${item.version} · ${item.category}",
                color = NovaPalette.TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 4.dp)
            )

            if (item.tags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item.tags.forEach { tag -> NovaTag(tag, tagAccent(tag)) }
                }
            }

            Text(
                text = item.description,
                color = NovaPalette.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )

            Text(
                text = "File: ${item.fileName.ifBlank { "(inferred from URL)" }} · ~${item.approxSizeMb} MB",
                color = NovaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 6.dp)
            )

            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NovaTag(item.license, NovaPalette.TextMuted)
                if (item.requiresKvm) {
                    NovaTag("Requires KVM", NovaPalette.Amber)
                }
                if (item.mirrorUrl.isNotBlank()) {
                    NovaTag("Mirror Available", NovaPalette.Emerald)
                }
                if (item.extraMirrors.isNotEmpty()) {
                    NovaTag("${item.extraMirrors.size} Extra Mirrors", NovaPalette.Emerald)
                }
            }

            DownloadControl(
                download = download,
                startLabel = "Download",
                onStartDownload = onStartDownload,
                onCancelDownload = onCancelDownload,
                browserUrl = item.downloadUrl
            )
        }
    }
}

/**
 * Download / Cancel / Retry button + live progress bar + speed and byte counters.
 *
 * When [browserUrl] is non-empty, a compact "Browser" button is placed alongside so
 * the user can open the direct link in the system browser if the in-app client is blocked.
 */
@Composable
private fun DownloadControl(
    download: RomDownloadState?,
    startLabel: String,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    browserUrl: String? = null
) {
    val status = download?.status
    val totalLabel = if (download != null && download.totalBytes > 0L) {
        RomDownloader.formatBytes(download.totalBytes)
    } else {
        "Unknown"
    }
    val browser = browserUrl?.trim().orEmpty()

    Column(
        modifier = Modifier.padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        when {
            download == null || status == DownloadStatus.IDLE -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DownloadButton(
                        label = startLabel,
                        onClick = onStartDownload,
                        modifier = Modifier.weight(1f)
                    )
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }

            status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED -> {
                Text(
                    text = "${download.percentLabel} · ${download.speedLabel} · " +
                        "${RomDownloader.formatBytes(download.downloadedBytes)} / $totalLabel",
                    color = NovaPalette.Cyan,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                LinearProgressIndicator(
                    progress = { download.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = NovaPalette.Cyan,
                    trackColor = NovaPalette.SurfaceMuted
                )
                Text(
                    text = "Saving as ${download.fileName} · Speed " +
                        RomDownloader.formatSpeed(download.speedBytesPerSec),
                    color = NovaPalette.TextMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", color = NovaPalette.Coral, fontSize = 12.sp)
                    }
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }

            status == DownloadStatus.COMPLETED -> {
                Text(
                    text = "Completed: ${download.fileName} · " +
                        RomDownloader.formatBytes(download.downloadedBytes),
                    color = NovaPalette.Emerald,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = download.errorMessage
                        ?: download.savedPath
                        ?: "Registered in local ROM library",
                    color = NovaPalette.TextMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2
                )
            }

            // Always surface errorMessage verbatim so the user can tell whether the
            // failure was a DNS error, HTTP 403, HTML interstitial, or install issue.
            status == DownloadStatus.FAILED -> {
                Text(
                    text = "Download Failed",
                    color = NovaPalette.Coral,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = download.errorMessage
                        ?: "Unknown error; tap \"Retry\" or open the link in \"Browser\".",
                    color = NovaPalette.Coral,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 5
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DownloadButton(
                        label = "Retry",
                        onClick = onStartDownload,
                        modifier = Modifier.weight(1f)
                    )
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }

            else -> {
                Text(
                    text = download.errorMessage ?: "Download cancelled",
                    color = NovaPalette.TextMuted,
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DownloadButton(
                        label = "Retry",
                        onClick = onStartDownload,
                        modifier = Modifier.weight(1f)
                    )
                    if (browser.isNotEmpty()) BrowserButton(url = browser)
                }
            }
        }
    }
}

@Composable
private fun DownloadButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = NovaPalette.Cyan,
            contentColor = Color(0xFF04121C)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Compact "Browser" fallback button that hands a direct URL to the system browser.
 *
 * Useful when a mirror rejects in-app `HttpURLConnection` requests by User-Agent or
 * region. Silently ignored if the device has no browser installed.
 */
@Composable
private fun BrowserButton(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    OutlinedButton(
        onClick = {
            val target = url.trim()
            if (target.isNotEmpty()) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(target))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        },
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        modifier = modifier
    ) {
        Icon(
            imageVector = Icons.Default.Public,
            contentDescription = null,
            tint = NovaPalette.Cyan,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "Browser",
            color = NovaPalette.Cyan,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// ------------------------------------------------------------------- helpers

/** Tag accent color mapping for quick visual scanning. */
private fun tagAccent(tag: String): Color = when {
    tag.contains("Recommended") -> NovaPalette.Emerald
    tag.contains("Mirror") || tag.contains("CDN") -> NovaPalette.Cyan
    tag.contains("MB") -> NovaPalette.Amber
    tag.contains("GMS") -> NovaPalette.Violet
    tag.contains("ARM64") || tag.contains("Android") -> NovaPalette.Cyan
    else -> NovaPalette.TextSecondary
}

/** Case-insensitive match against name, version, description, and tags. */
private fun matchesQuery(item: RomCatalogItem, query: String): Boolean {
    val keyword = query.trim()
    if (keyword.isEmpty()) return true
    val haystack = buildString {
        append(item.name)
        append(' ')
        append(item.version)
        append(' ')
        append(item.description)
        append(' ')
        append(item.tags.joinToString(" "))
    }
    return haystack.contains(keyword, ignoreCase = true)
}

/** Filters catalog entries by category, architecture, and search query. */
private fun filterCatalog(
    catalog: List<RomCatalogItem>,
    query: String,
    category: String,
    architecture: String
): List<RomCatalogItem> {
    val allCategories = CATEGORY_FILTERS.first()
    val allArchitectures = ARCHITECTURE_FILTERS.first()
    return catalog.filter { item ->
        val categoryOk = category == allCategories || item.category == category
        val archOk = when {
            architecture == allArchitectures -> true
            architecture == "ARM64" -> item.architecture == VmArchitecture.ARM64
            else -> item.architecture == VmArchitecture.X86_64
        }
        categoryOk && archOk && matchesQuery(item, query)
    }
}


@Composable
private fun AemuRootfsSection(
    images: List<AemuImageSummary>,
    importProgress: Float?,
    importStage: String,
    importStartedAtMs: Long?,
    onFastLocalClick: () -> Unit,
    onImportClick: () -> Unit,
    onCloneHostClick: () -> Unit,
    onCancelImport: () -> Unit,
    onCreateVm: (AemuImageSummary) -> Unit,
    onResetData: (AemuImageSummary) -> Unit,
    onCloneImage: (AemuImageSummary) -> Unit,
    onDelete: (AemuImageSummary) -> Unit
) {
    var elapsedSec by remember(importStartedAtMs) { mutableStateOf(0L) }
    LaunchedEffect(importStartedAtMs) {
        if (importStartedAtMs == null) {
            elapsedSec = 0L
        } else {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - importStartedAtMs) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, NovaPalette.Cyan.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Android Rootfs (AEMU Engine)",
                    color = NovaPalette.Cyan,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Zero-copy Fast Local import (Download/Documents) or multi-file SAF (.zip / .7z / .tar.gz / .img / .aessvm)",
                    color = NovaPalette.TextMuted,
                    fontSize = 11.sp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onFastLocalClick,
                    enabled = importProgress == null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NovaPalette.Cyan,
                        contentColor = Color(0xFF04121C)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Fast Local", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onImportClick,
                    enabled = importProgress == null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("SAF Import (Multi)", color = NovaPalette.Cyan, fontSize = 12.sp)
                }
            }
            OutlinedButton(
                onClick = onCloneHostClick,
                enabled = importProgress == null,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clone Host System (Root · Experimental)", color = NovaPalette.Emerald, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            if (importProgress != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val mins = elapsedSec / 60
                        val secs = elapsedSec % 60
                        val timer = String.format("%02d:%02d", mins, secs)
                        Text(
                            text = "${importStage.ifBlank { "Importing Android rootfs…" }}  [$timer]",
                            color = NovaPalette.TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onCancelImport,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text("Cancel", color = NovaPalette.Coral, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (importProgress < 0f) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = NovaPalette.Cyan,
                            trackColor = NovaPalette.SurfaceElevated
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { importProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = NovaPalette.Cyan,
                            trackColor = NovaPalette.SurfaceElevated
                        )
                    }
                }
            }

            if (images.isEmpty()) {
                Text(
                    text = "No AEMU Android images imported yet. Use Fast Local for zero-copy unpacking from Download/Documents, or SAF Import.",
                    color = NovaPalette.TextMuted,
                    fontSize = 12.sp
                )
            } else {
                images.forEach { img ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NovaPalette.SurfaceElevated)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = img.name,
                                color = NovaPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onDelete(img) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete image",
                                    tint = NovaPalette.Coral,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NovaTag("API ${img.api}", NovaPalette.Cyan)
                            NovaTag(img.engine, NovaPalette.Emerald)
                            NovaTag(img.abi, NovaPalette.TextSecondary)
                            if (img.sizeBytes > 0L) {
                                NovaTag(formatBytes(img.sizeBytes), NovaPalette.TextMuted)
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onCreateVm(img) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Create VM", color = NovaPalette.Cyan, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { onResetData(img) },
                                enabled = importProgress == null,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Reset /data", color = NovaPalette.Amber, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { onCloneImage(img) },
                                enabled = importProgress == null,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Clone", color = NovaPalette.TextSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FastLocalFirmwareDialog(
    files: List<LocalFirmwareCandidate>,
    hasAllFilesAccess: Boolean,
    onGrantAllFilesAccess: () -> Unit,
    onRefresh: () -> Unit,
    onImportSelected: (List<LocalFirmwareCandidate>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedPaths by remember(files) { mutableStateOf(setOf<String>()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NovaPalette.SurfaceElevated,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Fast Local Import (Zero-Copy)",
                    color = NovaPalette.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Rescan", tint = NovaPalette.Cyan)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!hasAllFilesAccess) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = NovaPalette.Amber.copy(alpha = 0.14f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Grant All Files Access to read ROMs directly from Download/Documents with zero SAF copy overhead.",
                                color = NovaPalette.Amber,
                                fontSize = 11.sp
                            )
                            Button(
                                onClick = onGrantAllFilesAccess,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NovaPalette.Amber,
                                    contentColor = Color(0xFF1A1206)
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Grant All Files Access", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (files.isEmpty()) {
                    Text(
                        text = "No firmware files (.zip, .7z, .img, .tar.gz, .aessvm) found in Download / Documents / AEmulatorPlus.",
                        color = NovaPalette.TextMuted,
                        fontSize = 12.sp
                    )
                } else {
                    Text(
                        text = "Tap one or more files (e.g. system.img + boot.img) to unpack directly without copying:",
                        color = NovaPalette.TextSecondary,
                        fontSize = 11.sp
                    )
                    files.forEach { f ->
                        val checked = f.path in selectedPaths
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (checked) NovaPalette.Cyan.copy(alpha = 0.14f) else NovaPalette.Surface)
                                .clickable {
                                    selectedPaths = if (checked) selectedPaths - f.path else selectedPaths + f.path
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selectedPaths = if (it) selectedPaths + f.path else selectedPaths - f.path
                                }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = f.name,
                                    color = NovaPalette.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${f.folder} · ${formatBytes(f.sizeBytes)}",
                                    color = NovaPalette.TextMuted,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedPaths.isNotEmpty(),
                onClick = {
                    val chosen = files.filter { it.path in selectedPaths }
                    if (chosen.isNotEmpty()) onImportSelected(chosen)
                }
            ) {
                Text(
                    text = if (selectedPaths.size > 1) "Import (${selectedPaths.size})" else "Fast Import",
                    color = if (selectedPaths.isNotEmpty()) NovaPalette.Cyan else NovaPalette.TextMuted,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
