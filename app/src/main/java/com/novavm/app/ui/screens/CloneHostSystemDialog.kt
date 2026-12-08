package com.novavm.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.novavm.app.engine.AemuImageSummary
import com.novavm.app.ui.HostCloneUiState
import com.novavm.app.ui.NovaVmViewModel
import com.novavm.app.ui.components.NovaTag
import com.novavm.app.ui.components.formatBytes
import com.novavm.app.ui.theme.NovaPalette
import kotlinx.coroutines.delay

@Composable
fun CloneHostSystemDialog(
    vm: NovaVmViewModel,
    onCreateVm: (AemuImageSummary) -> Unit,
    onDismiss: () -> Unit
) {
    val cloneState by vm.hostClone.collectAsState()
    var step by remember { mutableIntStateOf(1) }
    var vmName by remember { mutableStateOf(cloneState.hostInfo.defaultVmName) }
    var search by remember { mutableStateOf("") }
    var selectedNames by remember(cloneState.partitions) {
        mutableStateOf(
            cloneState.partitions.filter { it.required || it.preselected }.map { it.name }.toSet()
        )
    }
    var importVendorServices by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!cloneState.cloning) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !cloneState.cloning)
    ) {
        Surface(
            color = NovaPalette.Background,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        enabled = !cloneState.cloning,
                        onClick = {
                            if (step == 2) step = 1 else onDismiss()
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = NovaPalette.TextPrimary
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Clone Host System (Experimental)",
                            color = NovaPalette.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Step $step/3",
                            color = NovaPalette.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                CloneStepperRow(currentStep = step)
                Spacer(Modifier.height(14.dp))

                Box(Modifier.weight(1f)) {
                    when (step) {
                        1 -> CloneStepOne(
                            state = cloneState,
                            vmName = vmName,
                            onVmNameChange = { vmName = it },
                            onVerifyRoot = { vm.verifyHostRoot() }
                        )
                        2 -> CloneStepTwo(
                            state = cloneState,
                            search = search,
                            onSearchChange = { search = it },
                            selectedNames = selectedNames,
                            onToggle = { name, checked ->
                                selectedNames = if (checked) selectedNames + name else selectedNames - name
                            },
                            onSelectAll = {
                                selectedNames = cloneState.partitions.map { it.name }.toSet()
                            },
                            onRequiredOnly = {
                                selectedNames = cloneState.partitions.filter { it.required }.map { it.name }.toSet()
                            },
                            onRestoreDefaults = {
                                selectedNames = cloneState.partitions
                                    .filter { it.required || it.preselected }
                                    .map { it.name }
                                    .toSet()
                            },
                            importVendorServices = importVendorServices,
                            onToggleVendorServices = { importVendorServices = it }
                        )
                        else -> CloneStepThree(
                            state = cloneState,
                            onCancel = { vm.cancelHostClone() },
                            onCreateVm = { img ->
                                onCreateVm(img)
                                onDismiss()
                            },
                            onDone = onDismiss
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                // Bottom action bar
                when (step) {
                    1 -> {
                        Button(
                            onClick = {
                                if (cloneState.partitions.isEmpty()) vm.scanHostPartitions()
                                step = 2
                            },
                            enabled = cloneState.rootGranted,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NovaPalette.Emerald,
                                contentColor = Color(0xFF04121C)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("Next Step", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                    2 -> {
                        val chosen = cloneState.partitions.filter { it.name in selectedNames }
                        val totalBytes = chosen.sumOf { it.sizeBytes }
                        Text(
                            text = "Selected: ${chosen.size} partition(s) · ${formatBytes(totalBytes)}",
                            color = NovaPalette.TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { step = 1 },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("Previous Step", color = NovaPalette.TextPrimary, fontSize = 13.sp)
                            }
                            Button(
                                onClick = {
                                    step = 3
                                    vm.startHostClone(
                                        imageName = vmName.trim().ifBlank { cloneState.hostInfo.defaultVmName },
                                        selectedPartitions = chosen,
                                        importVendorServices = importVendorServices
                                    )
                                },
                                enabled = chosen.any { it.name == "system" } && !cloneState.scanningPartitions,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NovaPalette.Emerald,
                                    contentColor = Color(0xFF04121C)
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Start Cloning", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        }
                    }
                    else -> {
                        if (!cloneState.cloning && cloneState.clonedImage == null) {
                            OutlinedButton(
                                onClick = { step = 2 },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Text("Back to Partition Selection", color = NovaPalette.Cyan)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloneStepperRow(currentStep: Int) {
    val labels = listOf("Current System", "Select Partition", "Clone")
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        labels.forEachIndexed { idx, label ->
            val num = idx + 1
            val done = num < currentStep
            val active = num == currentStep
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                active -> NovaPalette.Emerald
                                done -> NovaPalette.Emerald.copy(alpha = 0.25f)
                                else -> NovaPalette.SurfaceElevated
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = NovaPalette.Emerald,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Text(
                            text = num.toString(),
                            color = if (active) Color(0xFF04121C) else NovaPalette.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = label,
                    color = if (active) NovaPalette.Emerald else NovaPalette.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CloneStepOne(
    state: HostCloneUiState,
    vmName: String,
    onVmNameChange: (String) -> Unit,
    onVerifyRoot: () -> Unit
) {
    val info = state.hostInfo
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = NovaPalette.Amber.copy(alpha = 0.14f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, NovaPalette.Amber.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = NovaPalette.Amber, modifier = Modifier.size(18.dp))
                Text(
                    text = "Experimental feature. Some OEM systems may fail to boot or have limited hardware support inside AEMU.",
                    color = NovaPalette.Amber,
                    fontSize = 12.sp
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Grant NovaVM root (su) access to read this device's system partitions.",
                    color = NovaPalette.TextSecondary,
                    fontSize = 13.sp
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onVerifyRoot,
                        enabled = !state.checkingRoot,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (state.checkingRoot) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = if (state.rootChecked) "Check Again" else "Verify Root Access",
                            color = NovaPalette.Cyan,
                            fontSize = 12.sp
                        )
                    }
                    if (state.rootChecked) {
                        NovaTag(
                            text = if (state.rootGranted) "Root Granted (su)" else "Root Denied",
                            color = if (state.rootGranted) NovaPalette.Emerald else NovaPalette.Coral
                        )
                    }
                }
                if (!state.error.isNullOrBlank() && !state.rootGranted) {
                    Text(state.error, color = NovaPalette.Coral, fontSize = 11.sp)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Current System",
                    color = NovaPalette.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                HostInfoRow("Device", info.device)
                HostInfoRow("Device Codename", info.codename)
                HostInfoRow("System Version", info.systemVersion)
                HostInfoRow("Android Version", info.androidVersion)
                HostInfoRow("Build", info.buildId)
                HostInfoRow("Security Patch", info.securityPatch)
                HostInfoRow("Supported ABIs", info.supportedAbis)
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = vmName,
                    onValueChange = onVmNameChange,
                    label = { Text("VM / Image Name", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun HostInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = NovaPalette.TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.width(126.dp)
        )
        Text(
            text = value.ifBlank { "—" },
            color = NovaPalette.TextPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CloneStepTwo(
    state: HostCloneUiState,
    search: String,
    onSearchChange: (String) -> Unit,
    selectedNames: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onSelectAll: () -> Unit,
    onRequiredOnly: () -> Unit,
    onRestoreDefaults: () -> Unit,
    importVendorServices: Boolean,
    onToggleVendorServices: (Boolean) -> Unit
) {
    val visible = remember(state.partitions, search) {
        val q = search.trim()
        if (q.isBlank()) state.partitions
        else state.partitions.filter { it.name.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true) }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Choose Partitions to Clone",
            color = NovaPalette.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "If the cloned system fails to boot, try adding or removing OEM partitions that depend on device hardware.",
            color = NovaPalette.TextMuted,
            fontSize = 12.sp
        )
        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = NovaPalette.TextMuted) },
            placeholder = { Text("Search partition", fontSize = 13.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            TextButton(onClick = onSelectAll) {
                Text("Select All", color = NovaPalette.Emerald, fontSize = 12.sp)
            }
            TextButton(onClick = onRequiredOnly) {
                Text("Required Only", color = NovaPalette.Emerald, fontSize = 12.sp)
            }
            TextButton(onClick = onRestoreDefaults) {
                Text("Restore Defaults", color = NovaPalette.Emerald, fontSize = 12.sp)
            }
        }

        if (state.scanningPartitions) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = NovaPalette.Cyan)
                    Text("Scanning host partitions via su…", color = NovaPalette.TextSecondary, fontSize = 12.sp)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                visible.forEach { part ->
                    val checked = part.required || (part.name in selectedNames)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NovaPalette.Surface)
                            .clickable(enabled = !part.required) { onToggle(part.name, !checked) }
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checked,
                                enabled = !part.required,
                                onCheckedChange = { if (!part.required) onToggle(part.name, it) }
                            )
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = part.name,
                                        color = NovaPalette.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (part.required) {
                                        NovaTag("Necessary", NovaPalette.Coral)
                                    }
                                }
                                Text(
                                    text = "${formatBytes(part.sizeBytes)} · ${part.description}",
                                    color = NovaPalette.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        if (part.name == "vendor" && checked) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 32.dp, top = 4.dp)
                                    .clickable { onToggleVendorServices(!importVendorServices) },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = importVendorServices,
                                    onCheckedChange = onToggleVendorServices
                                )
                                Text(
                                    text = "Import Vendor Services (/vendor/etc/init/*.rc)",
                                    color = NovaPalette.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloneStepThree(
    state: HostCloneUiState,
    onCancel: () -> Unit,
    onCreateVm: (AemuImageSummary) -> Unit,
    onDone: () -> Unit
) {
    var elapsedSec by remember(state.startedAtMs) { mutableStateOf(0L) }
    LaunchedEffect(state.startedAtMs, state.cloning) {
        val start = state.startedAtMs
        if (start == null || !state.cloning) {
            return@LaunchedEffect
        }
        while (state.cloning) {
            elapsedSec = ((System.currentTimeMillis() - start) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = NovaPalette.Surface),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val mins = elapsedSec / 60
                val secs = elapsedSec % 60
                val timer = String.format("%02d:%02d", mins, secs)
                Text(
                    text = if (state.cloning) "Cloning Host System… [$timer]" else state.stage.ifBlank { "Ready" },
                    color = if (state.clonedImage != null) NovaPalette.Emerald else NovaPalette.Cyan,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (state.cloning) {
                    Text(
                        text = state.stage,
                        color = NovaPalette.TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = NovaPalette.Emerald,
                        trackColor = NovaPalette.SurfaceElevated
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onCancel) {
                            Text("Cancel Clone", color = NovaPalette.Coral, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (!state.error.isNullOrBlank()) {
                    Text(
                        text = "Error: ${state.error}",
                        color = NovaPalette.Coral,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                state.clonedImage?.let { img ->
                    Text(
                        text = "${img.name} · API ${img.api} · ${img.engine} · ${formatBytes(img.sizeBytes)}",
                        color = NovaPalette.TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onCreateVm(img) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NovaPalette.Cyan,
                                contentColor = Color(0xFF04121C)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Create VM Now", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onDone,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Done", color = NovaPalette.TextPrimary)
                        }
                    }
                }
            }
        }
    }
}
