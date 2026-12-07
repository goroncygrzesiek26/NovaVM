package com.novavm.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.novavm.app.MainActivity
import com.novavm.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Foreground keep-alive service for screen-off background execution.
 *
 * When the screen turns off, Android gradually freezes background processes (Doze / App Standby),
 * which suspends running VMs. This service does two things:
 *
 *  1. Pins itself with a persistent `IMPORTANCE_LOW` foreground notification to prevent eviction;
 *  2. Holds a [PowerManager.PARTIAL_WAKE_LOCK] (tag `NovaVM:KeepAlive`) so the CPU keeps
 *     scheduling QEMU / RFB threads while the screen is off.
 *
 * Follows the same notification conventions as `FloatingVmService`: `novavm_` channel id prefix,
 * `ic_stat_novavm` small icon, `setOngoing(true) + setSilent(true)`, `FOREGROUND_SERVICE_IMMEDIATE`,
 * and calling `startForeground()` as the first substantive action in [onStartCommand]
 * (required on Android 12+ / 14+).
 *
 * Notification strings use string literals rather than `R.string.*` to keep this service
 * self-contained without coupling to string resource entries.
 *
 * Integrators must also declare in `AndroidManifest.xml`:
 * `<service android:name=".overlay.KeepAliveService" android:exported="false"
 *          android:foregroundServiceType="specialUse" />`
 * (`FOREGROUND_SERVICE_SPECIAL_USE` and `WAKE_LOCK` permissions are already declared).
 */
class KeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var runningCount: Int = 0

    /** Main-thread Handler used strictly to periodically renew the wake lock (no I/O). */
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Periodic wake-lock renewal runnable.
     *
     * `acquire(timeout)` uses a bounded timeout so it can never leak: even if the process is
     * force-killed before `onDestroy` runs, the system releases it automatically. To support
     * long screen-off sessions, we re-acquire every [WAKE_LOCK_TIMEOUT_MS] / 2.
     *
     * Renewal must pass `renew = true` (release then re-acquire): calling `acquire()` on an
     * already-held timed lock does not extend its timeout and would let it silently expire,
     * leaving up to [WAKE_LOCK_TIMEOUT_MS] / 2 where the CPU could sleep.
     */
    private val reArmWakeLock = object : Runnable {
        override fun run() {
            acquireWakeLock(renew = true)
            mainHandler.postDelayed(this, WAKE_LOCK_TIMEOUT_MS / 2)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Promote to foreground immediately: delaying startForeground() after
        // startForegroundService triggers ForegroundServiceDidNotStartInTime on Android 12+
        // and tears down the service on Android 14+. Any I/O must come afterward.
        ensureNotificationChannel()
        runningCount = (intent?.getIntExtra(EXTRA_RUNNING_COUNT, runningCount) ?: runningCount)
            .coerceAtLeast(0)

        // If notifications are disabled or foreground start is disallowed, startForeground throws;
        // letting it propagate would crash the process, so degrade gracefully by stopping quietly.
        val promoted = runCatching {
            startForeground(NOTIFICATION_ID, buildNotification(runningCount))
        }.isSuccess
        if (!promoted) {
            stopTicking()
            markRunning(false)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_STOP) {
            stopTicking()
            markRunning(false)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        markRunning(true)
        acquireWakeLock()
        mainHandler.removeCallbacks(reArmWakeLock)
        mainHandler.postDelayed(reArmWakeLock, WAKE_LOCK_TIMEOUT_MS / 2)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Stay alive when swiped from Recents (expected behavior for screen-off keep-alive). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // START_STICKY restarts the process; renew the wake lock and reschedule the renewal
        // task here so it doesn't expire if onStartCommand isn't re-invoked.
        acquireWakeLock(renew = true)
        mainHandler.removeCallbacks(reArmWakeLock)
        mainHandler.postDelayed(reArmWakeLock, WAKE_LOCK_TIMEOUT_MS / 2)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopTicking()
        markRunning(false)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    /** Cancels renewal callbacks and releases the wake lock; safe to call repeatedly. */
    private fun stopTicking() {
        mainHandler.removeCallbacks(reArmWakeLock)
        releaseWakeLock()
    }

    // ------------------------------------------------------------ wake lock

    /**
     * Acquires (or renews) the partial wake lock.
     *
     * [renew] is used for periodic renewal: a timed `acquire(timeout)` cannot be extended
     * in place, so a non-reference-counted lock must be released and re-acquired. Both run
     * synchronously on the main thread with no suspension point in between.
     */
    private fun acquireWakeLock(renew: Boolean = false) {
        if (!renew && wakeLock?.isHeld == true) return
        val powerManager = getSystemService(PowerManager::class.java) ?: return
        if (renew) releaseWakeLock()
        val lock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        // Non-reference-counted: repeated acquire/release calls won't unbalance or leak.
        lock.setReferenceCounted(false)
        runCatching { lock.acquire(WAKE_LOCK_TIMEOUT_MS) }
            .onSuccess { wakeLock = lock }
            .onFailure { runCatching { if (lock.isHeld) lock.release() } }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        wakeLock = null
        runCatching { if (lock.isHeld) lock.release() }
    }

    // -------------------------------------------------------- notification

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_TITLE,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = CHANNEL_DESCRIPTION
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(count: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Stop action is handled directly by this service without any extra component.
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (count > 0) {
            "Keeping $count VM(s) alive · Continues running with screen off"
        } else {
            "Waiting for VM to start · Auto keep-alive when screen turns off"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_novavm)
            .setContentTitle(NOTIFICATION_TITLE)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, ACTION_STOP_LABEL, stopIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    // ------------------------------------------------------------- helpers

    private fun markRunning(value: Boolean) {
        runningState.value = value
    }

    companion object {
        /** Fixed channel ID for settings and diagnostics lookups. */
        const val CHANNEL_ID = "novavm_keepalive"

        /** Channel display name (literal string, independent of strings.xml). */
        const val CHANNEL_TITLE = "NovaVM Keep-Alive"

        const val CHANNEL_DESCRIPTION = "Keeps virtual machines running while the screen is off"

        /** Foreground notification title. */
        const val NOTIFICATION_TITLE = "NovaVM Keep-Alive Active"

        const val ACTION_STOP_LABEL = "Stop"

        /** Wake lock tag visible in `dumpsys power` as `NovaVM:KeepAlive`. */
        const val WAKE_LOCK_TAG = "NovaVM:KeepAlive"

        const val EXTRA_RUNNING_COUNT = "com.novavm.app.extra.RUNNING_VM_COUNT"

        /** Per-acquisition wake lock timeout; renewal runs at half this interval. */
        const val WAKE_LOCK_TIMEOUT_MS = 10L * 60L * 1000L

        private const val NOTIFICATION_ID = 4301
        private const val ACTION_STOP = "com.novavm.app.action.STOP_KEEPALIVE"

        private val runningState = MutableStateFlow(false)

        /** Whether the keep-alive service is running; Compose/ViewModels can collect this StateFlow. */
        val isRunning: StateFlow<Boolean> = runningState.asStateFlow()

        /**
         * Starts (or refreshes) the keep-alive service.
         *
         * Safe to call repeatedly: if already running, updates the displayed VM count to
         * [runningCount] without recreating the channel or leaking wake locks.
         */
        fun start(context: Context, runningCount: Int) {
            val intent = Intent(context, KeepAliveService::class.java)
                .putExtra(EXTRA_RUNNING_COUNT, runningCount.coerceAtLeast(0))
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        /** Stops keep-alive (VMs return to normal OS background lifecycle management). */
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, KeepAliveService::class.java)) }
            runningState.value = false
        }

        /**
         * Builds the system dialog Intent to request ignoring battery optimizations.
         *
         * Returns `null` if unnecessary (below Android 6.0 or already exempted).
         * Callers launch the returned non-null Intent via `startActivity`.
         */
        fun requestIgnoreBatteryOptimizationsIntent(context: Context): Intent? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
            val powerManager = context.getSystemService(PowerManager::class.java) ?: return null
            val alreadyIgnoring = runCatching {
                powerManager.isIgnoringBatteryOptimizations(context.packageName)
            }.getOrDefault(false)
            if (alreadyIgnoring) return null
            return Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
