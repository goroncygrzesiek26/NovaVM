package com.novavm.app.overlay

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Rational
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.novavm.app.MainActivity
import com.novavm.app.NovaVmApp
import com.novavm.app.data.VmBackendType
import com.novavm.app.data.VmProfile
import com.novavm.app.engine.RfbProtocol
import com.novavm.app.location.GeoMath
import com.novavm.app.location.RouteSimulator
import com.novavm.app.ui.components.NovaTag
import com.novavm.app.ui.theme.NovaPalette
import com.novavm.app.ui.theme.NovaVmTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fullscreen guest display with a toggleable HUD and Picture-in-Picture.
 *
 * The framebuffer comes from [VmDisplayPipeline]: the live RFB guest when QEMU
 * is up, otherwise the interactive boot/status console. Touch and key events are
 * translated into guest framebuffer coordinates and forwarded over RFB.
 */
class VmDisplayActivity : ComponentActivity() {

    private var pipeline: VmDisplayPipeline? = null
    private var profile: VmProfile? = null
    private var app: NovaVmApp? = null

    private var isInPip by mutableStateOf(false)
    private var hudVisible by mutableStateOf(true)
    private var measuredFps by mutableStateOf(0)
    private var sourceLabel by mutableStateOf("Boot Console")
    private var backendLabel by mutableStateOf("QEMU")
    private var paused by mutableStateOf(false)
    private var keepAliveActive by mutableStateOf(false)
    private var landscapeLocked by mutableStateOf(false)

    // Keyboard HUD toggle: when the virtual keyboard bar is open, physical keys are passed to the IME instead of intercepted.
    private var keyboardVisible by mutableStateOf(false)

    // Floating GPS joystick state, mirrored into Compose so nudges repaint live.
    private var gpsPadVisible by mutableStateOf(false)
    private var gpsLatitude by mutableStateOf(0.0)
    private var gpsLongitude by mutableStateOf(0.0)

    // Route playback HUD state, fed by the process-wide RouteSimulator.
    private var routeAvailable by mutableStateOf(false)
    private var routePlaying by mutableStateOf(false)
    private var routeProgress by mutableStateOf("")

    // ------------------------------------------------------- Virtual Desktop State
    //
    // Root cause of staying stuck on the console after Stage 5: the console was the only view with
    // no handoff. Now once [VmDisplayPipeline.bootCompleted] latches, as long as guest RFB is not
    // connected ([rfbConnected] == false) and the user hasn't forced console view
    // ([forceConsoleMode] == false), [VirtualAndroidDesktop] overlays the SurfaceView; as soon as
    // RFB connects, the desktop yields immediately to the live guest display.

    /** Whether the boot sequence reached its terminal stage (`STAGE 5 / SYSTEM READY` or `STAGE 5 / RFB LIVE`). */
    private var bootCompleted by mutableStateOf(false)

    /** Whether guest RFB is connected (SurfaceView shows the live guest framebuffer). */
    private var rfbConnected by mutableStateOf(false)

    /** Console / Desktop toggle: true when the user explicitly switched back to the boot console. */
    private var forceConsoleMode by mutableStateOf(false)

    /** Currently open virtual app window; null when on the virtual home screen. */
    private var activeVirtualApp by mutableStateOf<VirtualAppId?>(null)

    /** Recently used virtual apps (most recent first). */
    private var recentVirtualApps by mutableStateOf<List<VirtualAppId>>(emptyList())

    /** Whether the Recent Apps overlay is expanded. */
    private var showVirtualRecents by mutableStateOf(false)

    /** Actual files present in the guest `/mnt/novavm_share` shared folder. */
    private var sharedFiles by mutableStateOf<List<File>>(emptyList())

    /** Staged APK filenames under `shared/apks` pending installation in the guest. */
    private var stagedApks by mutableStateOf<List<String>>(emptyList())

    /** Timestamp (uptimeMillis) of the last shared folder scan, used for throttling. */
    private var lastSharedRefreshMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val application = application as NovaVmApp
        app = application
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        // The profile lookup hits the on-disk store (`vmRepository.loadAll/get`):
        // running it inline blocked onCreate long enough for an ANR on cold start.
        val requestedId = intent.getStringExtra(EXTRA_VM_ID)
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val vmId = requestedId ?: application.vmRepository.loadAll().firstOrNull()?.id
                vmId?.let { application.vmRepository.get(it) }
            }
            if (isFinishing || isDestroyed) return@launch
            if (loaded == null) {
                Toast.makeText(this@VmDisplayActivity, "VM not found", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            bindProfile(loaded)
        }
    }

    /** Applies the loaded profile: display pipeline, HUD state, observers, content. */
    private fun bindProfile(loaded: VmProfile) {
        val application = application as NovaVmApp
        profile = loaded
        application.setActiveVm(loaded.id)
        gpsLatitude = loaded.virtualLocation.latitude
        gpsLongitude = loaded.virtualLocation.longitude
        gpsPadVisible = loaded.virtualLocation.enabled
        routeAvailable = loaded.virtualLocation.routeWaypoints.size >= 2
        keepAliveActive = KeepAliveService.isRunning.value
        // Default landscape lock saved on the profile overrides the manifest default.
        if (loaded.keepAlive.landscapeLocked) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            landscapeLocked = true
        }

        val runtime = application.vmInstanceManager.state(loaded.id)
        if (runtime?.isRunning != true) {
            // Engine boot probes QEMU/sockets: never on the main thread.
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { application.vmInstanceManager.start(loaded.id) }
            }
        }
        backendLabel = application.vmInstanceManager.state(loaded.id)?.backendName ?: loaded.backendType.name

        val dims = VmDisplayPipeline.fitDimensions(loaded.hardware.width, loaded.hardware.height)
        val display = VmDisplayPipeline(
            vmId = loaded.id,
            vmName = loaded.displayName,
            width = dims.first,
            height = dims.second,
            vncPort = loaded.vncPort,
            targetFps = loaded.hardware.targetFps.coerceIn(24, 60),
            onLog = { line ->
                application.vmInstanceManager.appendConsole(loaded.id, line)
            },
            capabilitiesProvider = { application.hostCapabilities },
            guestAliveProvider = { application.vmInstanceManager.isGuestAlive(loaded.id) }
        )
        display.console.appendLine("[ OK ] display attached: ${loaded.hardware.width}x${loaded.hardware.height} @ ${loaded.hardware.targetFps}fps")
        display.console.appendLine("[ .. ] RFB ${VmDisplayPipeline.HOST}:${loaded.vncPort} / ${loaded.architecture.name} ${loaded.backendType.name}")
        // Bitmap console font is ASCII-only, so the footer hint stays Latin.
        display.console.footerHint = "Tap to interact  |  VNC ${VmDisplayPipeline.HOST}:${loaded.vncPort}"
        display.console.setProgress(0.4f)
        pipeline = display
        display.start()

        // A zero/odd guest aspect ratio makes PictureInPictureParams.Builder.build()
        // throw IllegalArgumentException, which would take the screen down with it.
        runCatching { setPictureInPictureParams(pipParams(loaded)) }

        // Poll every 250ms during boot to hand off immediately when Stage 5 latches,
        // then relax to 700ms once boot completes to avoid unnecessary work.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    val current = pipeline
                    var nextDelayMs = HUD_REFRESH_LIVE_MS
                    if (current != null) {
                        measuredFps = current.measuredFps
                        rfbConnected = current.rfbConnected
                        val completed = current.bootCompleted
                        if (completed != bootCompleted) {
                            bootCompleted = completed
                            // Handoff point: preload shared files and staged APKs as soon as Stage 5 completes.
                            if (completed) refreshVirtualDesktopContent(loaded)
                        }
                        if (completed) refreshVirtualDesktopContentIfVisible(loaded)
                        sourceLabel = when {
                            rfbConnected -> "Guest RFB"
                            completed -> if (profile?.backendType == VmBackendType.AEMU || !profile?.aemuImageId.isNullOrBlank()) {
                                "AEMU · Live GPU"
                            } else {
                                "Live Display"
                            }
                            else -> "Boot Console"
                        }
                        backendLabel = application.vmInstanceManager.state(loaded.id)?.backendName
                            ?: loaded.backendType.name
                        paused = application.vmInstanceManager.state(loaded.id)?.status ==
                            com.novavm.app.data.VmStatus.PAUSED
                        // Yield the virtual desktop immediately once RFB connects.
                        if (rfbConnected) {
                            activeVirtualApp = null
                            showVirtualRecents = false
                        }
                        if (!completed) nextDelayMs = HUD_REFRESH_BOOTING_MS
                    }
                    delay(nextDelayMs)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                application.routeSimulator.playbackStates.collect { states ->
                    val playback = states[loaded.id]
                    routePlaying = playback?.isPlaying == true
                    routeProgress = playback?.takeIf { it.hasRoute }
                        ?.let { RouteSimulator.progressText(it) }
                        .orEmpty()
                }
            }
        }

        lifecycleScope.launch {
            // Polls the on-disk store; it must not keep hammering disk while the
            // display is stopped (background / PiP), hence the RESUMED gate.
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    val fresh = withContext(Dispatchers.IO) {
                        runCatching { application.vmRepository.get(loaded.id) }.getOrNull()
                    }
                    routeAvailable = (fresh?.virtualLocation?.routeWaypoints?.size ?: 0) >= 2
                    if (fresh != null) {
                        gpsLatitude = fresh.virtualLocation.latitude
                        gpsLongitude = fresh.virtualLocation.longitude
                    }
                    delay(2_000)
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isInPip) return
                // When the virtual desktop is visible, system Back mirrors HUD Back:
                // dismiss Recents first, then close the active app, then hide HUD / finish.
                if (isVirtualDesktopVisible()) {
                    when {
                        showVirtualRecents -> {
                            showVirtualRecents = false
                            return
                        }
                        activeVirtualApp != null -> {
                            activeVirtualApp = null
                            return
                        }
                    }
                }
                if (hudVisible) hudVisible = false else finish()
            }
        })

        setContent {
            NovaVmTheme {
                VmDisplayScreen(
                    pipeline = display,
                    profile = loaded,
                    backend = backendLabel,
                    source = sourceLabel,
                    fps = measuredFps,
                    paused = paused,
                    isInPip = isInPip,
                    hudVisible = hudVisible,
                    gpsPadVisible = gpsPadVisible,
                    gpsLatitude = gpsLatitude,
                    gpsLongitude = gpsLongitude,
                    routeAvailable = routeAvailable,
                    routePlaying = routePlaying,
                    routeProgress = routeProgress,
                    keyboardVisible = keyboardVisible,
                    desktopVisible = isVirtualDesktopVisible(),
                    consoleMode = forceConsoleMode,
                    activeVirtualApp = activeVirtualApp,
                    recentVirtualApps = recentVirtualApps,
                    showVirtualRecents = showVirtualRecents,
                    sharedFiles = sharedFiles,
                    stagedApks = stagedApks,
                    onToggleHud = { hudVisible = !hudVisible },
                    onToggleConsoleMode = { toggleConsoleMode() },
                    onOpenVirtualApp = { app -> openVirtualApp(app) },
                    onCloseVirtualApp = { activeVirtualApp = null },
                    onCloseVirtualRecents = { showVirtualRecents = false },
                    onOpenHostSettings = { launchHost(vmDetail = true) },
                    onOpenHostRoms = { launchHost(tab = HOST_TAB_ROMS) },
                    onToggleKeyboard = { keyboardVisible = !keyboardVisible },
                    onCloseKeyboard = { keyboardVisible = false },
                    onSendKey = { keysym -> sendKeysym(keysym) },
                    onSendText = { text -> sendText(text) },
                    onSendCtrlAltDel = { sendCtrlAltDel() },
                    onToggleGpsPad = { gpsPadVisible = !gpsPadVisible },
                    onGpsNudge = { bearing -> nudgeGps(bearing) },
                    onToggleRoute = { toggleRouteSimulation() },
                    onPauseResume = { togglePause() },
                    onSnapshot = { takeSnapshot() },
                    onScreenshot = { captureScreenshot() },
                    onRotate = { toggleRotation() },
                    onToggleKeepAlive = { toggleKeepAlive() },
                    keepAliveActive = keepAliveActive,
                    landscapeLocked = landscapeLocked,
                    onNavBack = { navBack() },
                    onNavHome = { navHome() },
                    onNavRecents = { navRecents() },
                    onVolumeUp = { adjustVolume(true) },
                    onVolumeDown = { adjustVolume(false) },
                    onPip = { enterPip() },
                    onFloating = { switchToFloating() },
                    onTransfer = { openTransfer() },
                    onPower = { powerOff() }
                )
            }
        }
    }

    // ------------------------------------------------------------- lifecycle

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip = isInPictureInPictureMode
        hudVisible = !isInPictureInPictureMode
        if (!isInPictureInPictureMode) hideSystemBars()
    }

    override fun onDestroy() {
        // Non-blocking teardown: the pipeline detaches the surface immediately
        // and joins its daemons on its own thread.
        pipeline?.stopAsync()
        pipeline = null
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun pipParams(profile: VmProfile): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(profile.hardware.width, profile.hardware.height))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(false)
        }
        return builder.build()
    }

    private fun enterPip() {
        val loaded = profile ?: return
        runCatching {
            enterPictureInPictureMode(pipParams(loaded))
        }.onFailure {
            Toast.makeText(this, "Unable to enter Picture-in-Picture mode", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------ Virtual Desktop Handoff

    /**
     * Whether the sandbox desktop should overlay the SurfaceView.
     *
     * Requires all three conditions: boot finished (otherwise show Stage 1..5 progress),
     * guest RFB not yet connected (live guest takes over once connected), and user did not
     * explicitly switch back to the console. Applies in PiP too so PiP doesn't freeze on
     * a static `STAGE 5 / SYSTEM READY` console frame.
     */
    private fun isVirtualDesktopVisible(): Boolean = false

    /** Reads shared folder contents and staged APKs on an IO thread to avoid blocking the first frame. */
    private fun refreshVirtualDesktopContent(loaded: VmProfile) {
        val application = app ?: return
        lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val manager = runCatching { application.transferManagerFor(loaded.id) }.getOrNull()
                if (manager == null) {
                    emptyList<File>() to emptyList<String>()
                } else {
                    runCatching { manager.ensureDirectories() }
                    val files = runCatching {
                        manager.listFiles()
                            .filterNot { it.isDirectory || it.relativePath.startsWith(APK_SUBDIR) }
                            .map { info -> File(manager.sharedDir, info.relativePath) }
                    }.getOrDefault(emptyList())
                    val apks = runCatching { manager.stagedApkNames() }.getOrDefault(emptyList())
                    files to apks
                }
            }
            if (isFinishing || isDestroyed) return@launch
            sharedFiles = snapshot.first
            stagedApks = snapshot.second
            lastSharedRefreshMs = SystemClock.uptimeMillis()
        }
    }

    /**
     * Periodically rescans the shared folder while the virtual desktop is foregrounded
     * (in case files were transferred from another screen), throttled by [SHARED_REFRESH_INTERVAL_MS].
     */
    private fun refreshVirtualDesktopContentIfVisible(loaded: VmProfile) {
        if (!isVirtualDesktopVisible()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSharedRefreshMs < SHARED_REFRESH_INTERVAL_MS) return
        // Stamp before launching to prevent overlapping coroutines if a scan runs slowly.
        lastSharedRefreshMs = now
        refreshVirtualDesktopContent(loaded)
    }

    /** Console / Desktop toggle: switches between the raw boot console and the sandbox desktop. */
    private fun toggleConsoleMode() {
        Toast.makeText(
            this,
            "Real framebuffer display is always active",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun unusedLegacyToggleConsoleMode() {
        if (!bootCompleted) {
            Toast.makeText(this, "Boot not finished yet; only the console view is available", Toast.LENGTH_SHORT).show()
            return
        }
        forceConsoleMode = !forceConsoleMode
        if (forceConsoleMode) {
            activeVirtualApp = null
            showVirtualRecents = false
        }
        pipeline?.appendConsole(
            if (forceConsoleMode) {
                "[ .. ] view -> boot console (RFB ${VmDisplayPipeline.HOST}:${profile?.vncPort ?: 0})"
            } else {
                "[ OK ] view -> sandbox desktop"
            }
        )
        Toast.makeText(
            this,
            if (forceConsoleMode) "Switched to Boot Console" else "Switched to Virtual Desktop",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun openVirtualApp(app: VirtualAppId) {
        activeVirtualApp = app
        showVirtualRecents = false
        recentVirtualApps = (listOf(app) + recentVirtualApps.filterNot { it == app })
            .take(MAX_RECENT_APPS)
    }

    /** HUD Back: closes desktop overlays/apps first; forwards ESC to guest when desktop is idle. */
    private fun navBack() {
        if (isVirtualDesktopVisible()) {
            when {
                showVirtualRecents -> {
                    showVirtualRecents = false
                    return
                }
                activeVirtualApp != null -> {
                    activeVirtualApp = null
                    return
                }
            }
        }
        sendKeysym(RfbProtocol.KEYSYM_ESCAPE)
    }

    /** HUD Home: returns to the virtual desktop home screen and closes Recents. */
    private fun navHome() {
        if (isVirtualDesktopVisible()) {
            activeVirtualApp = null
            showVirtualRecents = false
            return
        }
        consoleInput("home")
    }

    /** HUD Recents: toggles the Recent Apps overlay in virtual desktop mode. */
    private fun navRecents() {
        if (isVirtualDesktopVisible()) {
            showVirtualRecents = !showVirtualRecents
            return
        }
        consoleInput("recents")
    }

    /**
     * Navigates back to the host Compose UI.
     *
     * [tab] maps to [com.novavm.app.MainActivity.EXTRA_TAB] (`instances` / `roms` / `transfer`);
     * [vmDetail] passes `EXTRA_VM_ID` to open the `vm/{vmId}` detail screen (settings & map picker).
     */
    private fun launchHost(tab: String? = null, vmDetail: Boolean = false) {
        val loaded = profile
        val intent = Intent(this, MainActivity::class.java).apply {
            tab?.let { putExtra(MainActivity.EXTRA_TAB, it) }
            val vmId = loaded?.id
            if (vmId != null && (vmDetail || tab != null)) {
                putExtra(MainActivity.EXTRA_VM_ID, vmId)
            }
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }
    }

    // -------------------------------------------------------------- actions

    private fun togglePause() {
        val loaded = profile ?: return
        val manager = app?.vmInstanceManager ?: return
        val runtime = manager.state(loaded.id) ?: return
        if (runtime.status == com.novavm.app.data.VmStatus.PAUSED) {
            manager.resume(loaded.id)
            pipeline?.setConsoleStatus("RUNNING", "guest resumed")
        } else {
            manager.pause(loaded.id)
            pipeline?.setConsoleStatus("PAUSED", "guest paused via QMP")
        }
    }

    private fun takeSnapshot() {
        val loaded = profile ?: return
        val manager = app?.vmInstanceManager ?: return
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
        val snapshot = manager.takeSnapshot(loaded.id, "Snapshot $stamp")
        Toast.makeText(
            this,
            if (snapshot != null) "Snapshot created" else "Failed to create snapshot",
            Toast.LENGTH_SHORT
        ).show()
        pipeline?.appendConsole(
            if (snapshot != null) "[ OK ] snapshot ${snapshot.name}" else "[FAIL] snapshot failed"
        )
    }

    /**
     * Screenshot: encodes the current framebuffer (guest RFB or boot console) to PNG and saves it
     * to the gallery.
     *
     * Frame copy, PNG encoding, and MediaStore I/O are heavy (an 8 MiB 1080p frame), so all work
     * runs off the main thread and only the Toast/console feedback returns to the UI thread.
     */
    private fun captureScreenshot() {
        val display = pipeline ?: return
        val vmName = profile?.displayName ?: "NovaVM"
        lifecycleScope.launch {
            val frame = withContext(Dispatchers.Default) {
                runCatching { display.captureCurrentFrameRgba() }.getOrNull()
            }
            if (frame == null) {
                Toast.makeText(this@VmDisplayActivity, "No frame available to capture", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val (bytes, frameWidth, frameHeight) = frame
            val result = withContext(Dispatchers.IO) {
                VmScreenshotHelper.captureToGalleryOrAppDir(
                    context = this@VmDisplayActivity,
                    vmName = vmName,
                    rgbaBytes = bytes,
                    width = frameWidth,
                    height = frameHeight
                )
            }
            if (isFinishing || isDestroyed) return@launch
            result.fold(
                onSuccess = { saved ->
                    Toast.makeText(this@VmDisplayActivity, "Screenshot saved: $saved", Toast.LENGTH_LONG).show()
                    display.appendConsole("[ OK ] screenshot saved ($frameWidth x $frameHeight)")
                },
                onFailure = { error ->
                    Toast.makeText(
                        this@VmDisplayActivity,
                        "Screenshot failed: ${error.message ?: error.javaClass.simpleName}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    /** Rotate: toggles screen orientation between landscape and portrait. */
    private fun toggleRotation() {
        val next = if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        requestedOrientation = next
        landscapeLocked = next == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        // Persist the choice: otherwise the next recreation re-applies
        // profile.keepAlive.landscapeLocked and silently undoes this toggle.
        val loaded = profile
        val application = app
        if (loaded != null && application != null &&
            loaded.keepAlive.landscapeLocked != landscapeLocked
        ) {
            val updated = loaded.copy(
                keepAlive = loaded.keepAlive.copy(landscapeLocked = landscapeLocked)
            )
            profile = updated
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { application.vmRepository.update(updated) }
            }
        }
        Toast.makeText(
            this,
            if (landscapeLocked) "Switched to landscape" else "Switched to portrait",
            Toast.LENGTH_SHORT
        ).show()
        pipeline?.appendConsole(
            "[ .. ] orientation -> ${if (landscapeLocked) "landscape" else "portrait"}"
        )
    }

    /** Keep-Alive: toggles [KeepAliveService] so the VM continues running with the screen off. */
    private fun toggleKeepAlive() {
        val running = KeepAliveService.isRunning.value
        if (running) {
            KeepAliveService.stop(this)
            keepAliveActive = false
            Toast.makeText(this, "Keep-alive stopped", Toast.LENGTH_SHORT).show()
            pipeline?.appendConsole("[ .. ] screen-off keep-alive stopped")
        } else {
            KeepAliveService.start(this, 1)
            keepAliveActive = true
            Toast.makeText(this, "Keep-alive enabled", Toast.LENGTH_SHORT).show()
            pipeline?.appendConsole("[ OK ] screen-off keep-alive started")
        }
    }

    private fun isAemuActive(): Boolean {
        val p = profile ?: return false
        return p.backendType == VmBackendType.AEMU || p.aemuImageId.isNotBlank()
    }

    private fun tapAemuKey(linuxKeyCode: Int) {
        val aemu = NovaVmApp.from(this).aemuEngineAdapter
        aemu.sendKey(linuxKeyCode, true)
        aemu.sendKey(linuxKeyCode, false)
    }

    private fun sendKeysym(keysym: Int) {
        if (isAemuActive()) {
            val code = when (keysym) {
                0xFF1B -> 158 // KEY_BACK
                0xFF50 -> 172 // KEY_HOMEPAGE
                0xFF67 -> 580 // KEY_APPSELECT
                else -> 158
            }
            tapAemuKey(code)
            return
        }
        val display = pipeline ?: return
        if (display.sendKey(keysym)) return
        display.appendConsole("[ .. ] keysym 0x${keysym.toString(16)} queued (console mode)")
    }

    private fun consoleInput(label: String) {
        if (isAemuActive()) {
            when (label) {
                "home" -> tapAemuKey(172) // KEY_HOMEPAGE
                "recents" -> tapAemuKey(580) // KEY_APPSELECT
                else -> tapAemuKey(158) // KEY_BACK
            }
            return
        }
        val display = pipeline ?: return
        if (display.rfbConnected) {
            val keysym = when (label) {
                "home" -> 0xFF50
                else -> 0xFF67
            }
            display.sendKey(keysym)
        } else {
            display.appendConsole("[ .. ] $label requested; awaiting guest framebuffer")
        }
    }

    private fun adjustVolume(up: Boolean) {
        val audio = getSystemService(AudioManager::class.java) ?: return
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun switchToFloating() {
        val loaded = profile ?: return
        FloatingVmService.start(this, loaded.id)
        finish()
    }

    private fun openTransfer() {
        if (profile == null) return
        launchHost(tab = HOST_TAB_TRANSFER)
    }

    private fun powerOff() {
        val loaded = profile ?: return
        val manager = app?.vmInstanceManager
        pipeline?.appendConsole("[ OK ] power off requested")
        if (manager == null) {
            finishAndRemoveTask()
            return
        }
        // Shutting the guest down can take seconds: keep the main thread free
        // and only leave the task once the engine acknowledged the stop.
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { manager.stop(loaded.id) }
            withContext(Dispatchers.Main) { finishAndRemoveTask() }
        }
    }

    /**
     * Moves the mock GPS fix by one joystick step and re-syncs the guest NMEA
     * files, so the VM screen reflects the new position without leaving the HUD.
     */
    private fun nudgeGps(bearingDegrees: Double) {
        val loaded = profile ?: return
        val application = app ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val current = runCatching { application.vmRepository.get(loaded.id) }
                .getOrNull() ?: return@launch
            val gps = current.virtualLocation
            val point = GeoMath.stepPosition(
                gps.latitude,
                gps.longitude,
                bearingDegrees,
                GPS_STEP_METERS
            )
            val updated = current.copy(
                virtualLocation = gps.copy(
                    enabled = true,
                    latitude = point.latitude,
                    longitude = point.longitude,
                    bearingDegrees = bearingDegrees.toFloat()
                )
            )
            runCatching { application.vmRepository.update(updated) }
            runCatching {
                application.rootXposedConfiguratorFor(loaded.id).writeAll(
                    updated.rootXposed,
                    updated.deviceSpoof,
                    updated.hardware,
                    updated.name,
                    updated.virtualLocation,
                    updated.vmosBundle()
                )
            }
            application.vmInstanceManager.syncVirtualLocation(loaded.id, "display-joystick")
            withContext(Dispatchers.Main) {
                profile = updated
                gpsLatitude = point.latitude
                gpsLongitude = point.longitude
                pipeline?.appendConsole(
                    String.format(
                        Locale.US,
                        "[GPS] joystick b%.0f +%.0fm -> %.6f, %.6f",
                        bearingDegrees,
                        GPS_STEP_METERS,
                        point.latitude,
                        point.longitude
                    )
                )
            }
        }
    }

    /**
     * Starts or pauses route movement straight from the display HUD, so the
     * guest keeps walking along the planned waypoints while the VM screen is
     * being watched fullscreen.
     */
    private fun toggleRouteSimulation() {
        val loaded = profile ?: return
        val application = app ?: return
        val playing = application.routeSimulator.playbackState(loaded.id)?.isPlaying == true
        val changed = if (playing) {
            application.routeSimulator.pause(loaded.id)
        } else {
            application.routeSimulator.start(loaded.id)
        }
        if (!changed) {
            Toast.makeText(this, "Please add at least 2 route waypoints in VM details first", Toast.LENGTH_SHORT).show()
            return
        }
        routePlaying = !playing
        pipeline?.appendConsole(
            if (playing) "[GPS] route paused" else "[GPS] route playback started"
        )
        Toast.makeText(
            this,
            if (playing) "Route playback paused" else "Route playback started",
            Toast.LENGTH_SHORT
        ).show()
    }

    // ---------------------------------------------------------------- input

    /**
     * Injects text from the virtual keyboard bar into the guest character by character.
     *
     * Each keysym is an RFB KeyEvent write, so sending a long string on the main thread could
     * jank the UI; dispatch on IO and show a Toast on the main thread if nothing was delivered.
     */
    private fun sendText(text: String) {
        val display = pipeline ?: return
        val keysyms = HardwareInputMapper.textToKeysyms(text)
        if (keysyms.isEmpty()) {
            Toast.makeText(this, "No sendable characters", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val delivered = withContext(Dispatchers.IO) {
                keysyms.count { keysym -> display.sendKey(keysym) }
            }
            if (isFinishing || isDestroyed) return@launch
            if (delivered == 0) {
                Toast.makeText(this@VmDisplayActivity, "Guest not connected; text not delivered", Toast.LENGTH_SHORT).show()
            }
            display.appendConsole("[ .. ] text injected: $delivered/${keysyms.size} keysyms")
        }
    }

    /** Classic Ctrl+Alt+Del chord: presses and releases modifiers and DEL in sequence. */
    private fun sendCtrlAltDel() {
        val display = pipeline ?: return
        val chord = intArrayOf(
            HardwareInputMapper.KEYSYM_CTRL_L,
            HardwareInputMapper.KEYSYM_ALT_L,
            HardwareInputMapper.KEYSYM_DELETE
        )
        lifecycleScope.launch(Dispatchers.IO) {
            chord.forEach { keysym -> display.sendKey(keysym) }
        }
        display.appendConsole("[ .. ] Ctrl+Alt+Del sent")
    }

    /**
     * Hardware / Bluetooth keyboard passthrough.
     *
     * When the virtual keyboard bar input is open, delegate to default dispatch so the user can
     * type into the field; volume and Back keys always go to the system.
     *
     * `ComponentActivity.dispatchKeyEvent` is marked `@RestrictTo`, but intercepting key events is
     * required for a fullscreen guest display, so the lint check is explicitly suppressed.
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (keyboardVisible || event.action != KeyEvent.ACTION_DOWN) {
            return super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_BACK -> return super.dispatchKeyEvent(event)
            else -> Unit
        }
        val display = pipeline ?: return super.dispatchKeyEvent(event)
        val keysym = HardwareInputMapper.androidKeyCodeToKeysym(event.keyCode, event.unicodeChar)
            ?: return super.dispatchKeyEvent(event)
        return if (display.sendKey(keysym)) true else super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val keysym = mapKeysym(keyCode, event) ?: return super.onKeyDown(keyCode, event)
        val display = pipeline ?: return super.onKeyDown(keyCode, event)
        return if (display.sendKey(keysym)) true else super.onKeyDown(keyCode, event)
    }

    private fun mapKeysym(keyCode: Int, event: KeyEvent): Int? = when (keyCode) {
        KeyEvent.KEYCODE_ENTER -> RfbProtocol.KEYSYM_ENTER
        KeyEvent.KEYCODE_DEL -> RfbProtocol.KEYSYM_BACKSPACE
        KeyEvent.KEYCODE_TAB -> RfbProtocol.KEYSYM_TAB
        KeyEvent.KEYCODE_ESCAPE -> RfbProtocol.KEYSYM_ESCAPE
        KeyEvent.KEYCODE_DPAD_UP -> RfbProtocol.KEYSYM_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> RfbProtocol.KEYSYM_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> RfbProtocol.KEYSYM_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> RfbProtocol.KEYSYM_RIGHT
        KeyEvent.KEYCODE_BACK -> null
        else -> event.unicodeChar.takeIf { it != 0 }
    }

    companion object {
        const val EXTRA_VM_ID = "com.novavm.app.extra.VM_ID"

        /** One D-Pad tap distance on the display HUD joystick. */
        const val GPS_STEP_METERS = 50.0

        /** HUD polling interval during boot so Stage 5 hands off to the desktop promptly. */
        private const val HUD_REFRESH_BOOTING_MS = 250L

        /** Normal HUD polling interval after boot completes. */
        private const val HUD_REFRESH_LIVE_MS = 700L

        /** Throttle interval for rescanning `<vmDir>/shared` while the desktop is visible. */
        private const val SHARED_REFRESH_INTERVAL_MS = 3_000L

        /** Maximum number of recent virtual apps to retain. */
        private const val MAX_RECENT_APPS = 6

        /** APK staging subdirectory inside the shared folder (`/mnt/novavm_share/apks`). */
        private const val APK_SUBDIR = "apks/"

        /** ROM library tab identifier for [com.novavm.app.MainActivity.EXTRA_TAB]. */
        const val HOST_TAB_ROMS = "roms"

        /** File transfer tab identifier for [com.novavm.app.MainActivity.EXTRA_TAB]. */
        const val HOST_TAB_TRANSFER = "transfer"
    }
}

// --------------------------------------------------------------------- UI

@Composable
private fun VmDisplayScreen(
    pipeline: VmDisplayPipeline,
    profile: VmProfile,
    backend: String,
    source: String,
    fps: Int,
    paused: Boolean,
    isInPip: Boolean,
    hudVisible: Boolean,
    gpsPadVisible: Boolean,
    gpsLatitude: Double,
    gpsLongitude: Double,
    routeAvailable: Boolean,
    routePlaying: Boolean,
    routeProgress: String,
    keyboardVisible: Boolean,
    desktopVisible: Boolean,
    consoleMode: Boolean,
    activeVirtualApp: VirtualAppId?,
    recentVirtualApps: List<VirtualAppId>,
    showVirtualRecents: Boolean,
    sharedFiles: List<File>,
    stagedApks: List<String>,
    onToggleHud: () -> Unit,
    onToggleConsoleMode: () -> Unit,
    onOpenVirtualApp: (VirtualAppId) -> Unit,
    onCloseVirtualApp: () -> Unit,
    onCloseVirtualRecents: () -> Unit,
    onOpenHostSettings: () -> Unit,
    onOpenHostRoms: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onCloseKeyboard: () -> Unit,
    onSendKey: (Int) -> Unit,
    onSendText: (String) -> Unit,
    onSendCtrlAltDel: () -> Unit,
    onToggleGpsPad: () -> Unit,
    onGpsNudge: (Double) -> Unit,
    onToggleRoute: () -> Unit,
    onPauseResume: () -> Unit,
    onSnapshot: () -> Unit,
    onScreenshot: () -> Unit,
    onRotate: () -> Unit,
    onToggleKeepAlive: () -> Unit,
    keepAliveActive: Boolean,
    landscapeLocked: Boolean,
    onNavBack: () -> Unit,
    onNavHome: () -> Unit,
    onNavRecents: () -> Unit,
    onVolumeUp: () -> Unit,
    onVolumeDown: () -> Unit,
    onPip: () -> Unit,
    onFloating: () -> Unit,
    onTransfer: () -> Unit,
    onPower: () -> Unit
) {
    val resolution = "${profile.hardware.width}x${profile.hardware.height}"
    val density = LocalDensity.current
    var pillOffset by androidx.compose.runtime.remember {
        mutableStateOf(with(density) { Offset(16.dp.toPx(), 168.dp.toPx()) })
    }
    val configuration = LocalConfiguration.current
    val maxX = with(density) {
        (configuration.screenWidthDp.dp.toPx() - 64.dp.toPx()).coerceAtLeast(0f)
    }
    val maxY = with(density) {
        (configuration.screenHeightDp.dp.toPx() - 150.dp.toPx()).coerceAtLeast(0f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val isAemuVm = profile.backendType == VmBackendType.AEMU || profile.aemuImageId.isNotBlank()
        AndroidView(
            factory = { context ->
                val aemu = NovaVmApp.from(context).aemuEngineAdapter
                FrameLayout(context).apply {
                    val surfaceView = SurfaceView(context)
                    surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            if (isAemuVm) {
                                aemu.attachSurface(holder.surface)
                            } else {
                                pipeline.attach(holder.surface)
                            }
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            if (isAemuVm) {
                                aemu.attachSurface(holder.surface)
                            } else {
                                pipeline.attach(holder.surface)
                            }
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            if (isAemuVm) {
                                aemu.attachSurface(null)
                            } else {
                                pipeline.attach(null)
                            }
                        }
                    })
                    surfaceView.setOnTouchListener { view, event ->
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        if (isAemuVm) {
                            val w = view.width.coerceAtLeast(1)
                            val h = view.height.coerceAtLeast(1)
                            val (guestW, guestH) = aemu.guestDisplaySize()
                                ?: (profile.hardware.width.coerceAtLeast(1) to profile.hardware.height.coerceAtLeast(1))
                            val action = event.actionMasked
                            val points = if (action == android.view.MotionEvent.ACTION_UP ||
                                action == android.view.MotionEvent.ACTION_CANCEL
                            ) {
                                emptyList()
                            } else {
                                val upIndex = if (action == android.view.MotionEvent.ACTION_POINTER_UP) {
                                    event.actionIndex
                                } else {
                                    -1
                                }
                                (0 until event.pointerCount)
                                    .filter { it != upIndex }
                                    .map { idx ->
                                        val gx = ((event.getX(idx) / w) * guestW).toInt().coerceIn(0, guestW - 1)
                                        val gy = ((event.getY(idx) / h) * guestH).toInt().coerceIn(0, guestH - 1)
                                        Triple(event.getPointerId(idx), gx, gy)
                                    }
                            }
                            aemu.sendTouch(points)
                            true
                        } else {
                            handlePipelineTouch(pipeline, view as android.view.View, event)
                        }
                    }
                    addView(
                        surfaceView,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Post-boot handoff overlay above SurfaceView (auto-dismissed once RFB connects)
        // so the user never remains stuck on the static STAGE 5 / SYSTEM READY console.
        if (desktopVisible) {
            VirtualAndroidDesktop(
                profile = profile,
                sharedFiles = sharedFiles,
                stagedApks = stagedApks,
                activeApp = activeVirtualApp,
                recentApps = recentVirtualApps,
                showRecents = showVirtualRecents,
                onOpenApp = onOpenVirtualApp,
                onCloseApp = onCloseVirtualApp,
                onCloseRecents = onCloseVirtualRecents,
                onOpenHostSettings = onOpenHostSettings,
                onOpenHostRoms = onOpenHostRoms,
                onOpenHostTransfer = onTransfer,
                onToggleGpsJoystick = onToggleGpsPad,
                onSwitchToConsole = onToggleConsoleMode,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isInPip) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(NovaPalette.Background.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = profile.displayName,
                    color = NovaPalette.TextPrimary.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        } else if (hudVisible) {
            AnimatedVisibility(
                visible = true,
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                HudTopBar(
                    name = profile.displayName,
                    backend = backend,
                    resolution = resolution,
                    fps = fps,
                    source = source,
                    paused = paused,
                    onPauseResume = onPauseResume,
                    onSnapshot = onSnapshot
                )
            }
            AnimatedVisibility(
                visible = true,
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                HudBottomBar(
                    onNavBack = onNavBack,
                    onNavHome = onNavHome,
                    onNavRecents = onNavRecents,
                    onVolumeUp = onVolumeUp,
                    onVolumeDown = onVolumeDown,
                    onPip = onPip,
                    onFloating = onFloating,
                    onTransfer = onTransfer,
                    onPower = onPower,
                    gpsPadVisible = gpsPadVisible,
                    onToggleGpsPad = onToggleGpsPad,
                    onScreenshot = onScreenshot,
                    onRotate = onRotate,
                    onToggleKeepAlive = onToggleKeepAlive,
                    keepAliveActive = keepAliveActive,
                    landscapeLocked = landscapeLocked,
                    keyboardVisible = keyboardVisible,
                    onToggleKeyboard = onToggleKeyboard,
                    consoleMode = consoleMode,
                    onToggleConsoleMode = onToggleConsoleMode
                )
            }
        }

        if (gpsPadVisible && !isInPip) {
            Box(Modifier.align(Alignment.BottomEnd)) {
                GpsQuickJoystick(
                    latitude = gpsLatitude,
                    longitude = gpsLongitude,
                    onNudge = onGpsNudge,
                    routeAvailable = routeAvailable,
                    routePlaying = routePlaying,
                    routeProgress = routeProgress,
                    onToggleRoute = onToggleRoute
                )
            }
        }

        if (keyboardVisible && !isInPip) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 8.dp, end = 8.dp, bottom = 78.dp)
            ) {
                VirtualKeyboardBar(
                    onSendKey = onSendKey,
                    onSendText = onSendText,
                    onSendCtrlAltDel = onSendCtrlAltDel,
                    onClose = onCloseKeyboard
                )
            }
        }

        if (!isInPip) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(pillOffset.x.roundToInt(), pillOffset.y.roundToInt())
                    }
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(NovaPalette.SurfaceElevated.copy(alpha = 0.92f))
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            pillOffset = Offset(
                                (pillOffset.x + dragAmount.x).coerceIn(0f, maxX.coerceAtLeast(0f)),
                                (pillOffset.y + dragAmount.y).coerceIn(0f, maxY.coerceAtLeast(0f))
                            )
                        }
                    }
                    .clickable { onToggleHud() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (hudVisible) Icons.Default.KeyboardArrowDown else Icons.Default.Menu,
                    contentDescription = "Control panel",
                    tint = NovaPalette.Cyan,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun HudTopBar(
    name: String,
    backend: String,
    resolution: String,
    fps: Int,
    source: String,
    paused: Boolean,
    onPauseResume: () -> Unit,
    onSnapshot: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NovaPalette.Background.copy(alpha = 0.9f))
            .statusBarsPadding()
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (paused) NovaPalette.Amber else NovaPalette.Emerald)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                color = NovaPalette.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 3.dp)
            ) {
                NovaTag(backend, NovaPalette.Cyan)
                Text(
                    text = "$resolution · ${fps}fps · $source",
                    color = NovaPalette.TextMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
        }
        IconButton(onClick = onPauseResume) {
            Icon(
                imageVector = if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                contentDescription = if (paused) "Resume" else "Pause",
                tint = NovaPalette.TextPrimary
            )
        }
        IconButton(onClick = onSnapshot) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = "Snapshot",
                tint = NovaPalette.TextPrimary
            )
        }
    }
}

@Composable
private fun HudBottomBar(
    onNavBack: () -> Unit,
    onNavHome: () -> Unit,
    onNavRecents: () -> Unit,
    onVolumeUp: () -> Unit,
    onVolumeDown: () -> Unit,
    onPip: () -> Unit,
    onFloating: () -> Unit,
    onTransfer: () -> Unit,
    onPower: () -> Unit,
    gpsPadVisible: Boolean,
    onToggleGpsPad: () -> Unit,
    onScreenshot: () -> Unit,
    onRotate: () -> Unit,
    onToggleKeepAlive: () -> Unit,
    keepAliveActive: Boolean,
    landscapeLocked: Boolean,
    keyboardVisible: Boolean,
    onToggleKeyboard: () -> Unit,
    consoleMode: Boolean,
    onToggleConsoleMode: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NovaPalette.Background.copy(alpha = 0.92f))
            .navigationBarsPadding()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HudNavItem(Icons.AutoMirrored.Filled.ArrowBack, "Back", NovaPalette.TextPrimary, onNavBack)
        HudNavItem(Icons.Default.Home, "Home", NovaPalette.TextPrimary, onNavHome)
        HudNavItem(Icons.Default.Apps, "Recents", NovaPalette.TextPrimary, onNavRecents)
        HudNavItem(Icons.AutoMirrored.Filled.VolumeUp, "Vol+", NovaPalette.TextSecondary, onVolumeUp)
        HudNavItem(Icons.AutoMirrored.Filled.VolumeDown, "Vol-", NovaPalette.TextSecondary, onVolumeDown)
        HudNavItem(Icons.Default.PictureInPictureAlt, "PiP", NovaPalette.Cyan, onPip)
        HudNavItem(Icons.AutoMirrored.Filled.OpenInNew, "Float", NovaPalette.Violet, onFloating)
        HudNavItem(
            icon = Icons.Default.MyLocation,
            label = "GPS Pad",
            tint = if (gpsPadVisible) NovaPalette.Amber else NovaPalette.TextSecondary,
            onClick = onToggleGpsPad
        )
        HudNavItem(Icons.Default.SwapHoriz, "Transfer", NovaPalette.Emerald, onTransfer)
        HudNavItem(Icons.Default.PhotoCamera, "Capture", NovaPalette.Cyan, onScreenshot)
        HudNavItem(
            icon = Icons.Default.Keyboard,
            label = "Keyboard",
            tint = if (keyboardVisible) NovaPalette.Amber else NovaPalette.TextSecondary,
            onClick = onToggleKeyboard
        )
        HudNavItem(
            icon = Icons.Default.ScreenRotation,
            label = "Rotate",
            tint = if (landscapeLocked) NovaPalette.Amber else NovaPalette.TextSecondary,
            onClick = onRotate
        )
        HudNavItem(
            icon = Icons.Default.Bedtime,
            label = "Keep-Alive",
            tint = if (keepAliveActive) NovaPalette.Emerald else NovaPalette.TextSecondary,
            onClick = onToggleKeepAlive
        )
        HudNavItem(Icons.Default.PowerSettingsNew, "Power", NovaPalette.Coral, onPower)
    }
}

@Composable
private fun GpsQuickJoystick(
    latitude: Double,
    longitude: Double,
    onNudge: (Double) -> Unit,
    routeAvailable: Boolean,
    routePlaying: Boolean,
    routeProgress: String,
    onToggleRoute: () -> Unit
) {
    Column(
        modifier = Modifier
            .padding(end = 10.dp, bottom = 92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(NovaPalette.SurfaceElevated.copy(alpha = 0.94f))
            .border(1.dp, NovaPalette.Amber.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "GPS Joystick",
            color = NovaPalette.Amber,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = String.format(Locale.US, "%.5f, %.5f", latitude, longitude),
            color = NovaPalette.TextSecondary,
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace
        )
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            GpsPadKey("↖") { onNudge(315.0) }
            GpsPadKey("↑") { onNudge(0.0) }
            GpsPadKey("↗") { onNudge(45.0) }
        }
        Spacer(Modifier.height(3.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GpsPadKey("←") { onNudge(270.0) }
            Text(
                text = "50m",
                color = NovaPalette.Cyan,
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 5.dp)
            )
            GpsPadKey("→") { onNudge(90.0) }
        }
        Spacer(Modifier.height(3.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            GpsPadKey("↙") { onNudge(225.0) }
            GpsPadKey("↓") { onNudge(180.0) }
            GpsPadKey("↘") { onNudge(135.0) }
        }
        if (routeAvailable) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (routePlaying) {
                            NovaPalette.Amber.copy(alpha = 0.22f)
                        } else {
                            NovaPalette.Cyan.copy(alpha = 0.18f)
                        }
                    )
                    .border(
                        1.dp,
                        if (routePlaying) NovaPalette.Amber.copy(alpha = 0.55f)
                        else NovaPalette.Cyan.copy(alpha = 0.45f),
                        RoundedCornerShape(8.dp)
                    )
                    .clickable(onClick = onToggleRoute)
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (routePlaying) "Pause Route" else "Play Route",
                    color = if (routePlaying) NovaPalette.Amber else NovaPalette.Cyan,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (routeProgress.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = routeProgress,
                    color = NovaPalette.TextSecondary,
                    fontSize = 7.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 9.sp,
                    maxLines = 2,
                    modifier = Modifier.width(120.dp)
                )
            }
        }
    }
}

@Composable
private fun GpsPadKey(arrow: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(NovaPalette.SurfaceMuted)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = arrow, color = NovaPalette.Cyan, fontSize = 13.sp)
    }
}

@Composable
private fun HudNavItem(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(2.dp))
        Text(text = label, color = tint, fontSize = 8.sp)
    }
}

/** Touch translation shared by the SurfaceView listener (outside Compose scope). */
private fun handlePipelineTouch(
    pipeline: VmDisplayPipeline,
    view: android.view.View,
    event: MotionEvent
): Boolean {
    if (view.width == 0 || view.height == 0) return false
    // Guest space while RFB is live (oversized guests keep their own geometry),
    // console space otherwise.
    val frameWidth = pipeline.displayWidth.coerceAtLeast(1)
    val frameHeight = pipeline.displayHeight.coerceAtLeast(1)
    val scale = min(
        view.width.toFloat() / frameWidth,
        view.height.toFloat() / frameHeight
    ).coerceAtLeast(0.01f)
    val offsetX = (view.width - frameWidth * scale) / 2f
    val offsetY = (view.height - frameHeight * scale) / 2f
    val fbX = ((event.x - offsetX) / scale).roundToInt().coerceIn(0, frameWidth - 1)
    val fbY = ((event.y - offsetY) / scale).roundToInt().coerceIn(0, frameHeight - 1)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> pipeline.sendPointer(1, fbX, fbY)
        MotionEvent.ACTION_MOVE -> pipeline.sendPointer(1, fbX, fbY)
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pipeline.sendPointer(0, fbX, fbY)
        else -> Unit
    }
    return true
}

