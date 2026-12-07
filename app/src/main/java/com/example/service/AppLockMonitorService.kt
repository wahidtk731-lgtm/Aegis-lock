package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.AegisLockApplication
import com.example.MainActivity
import com.example.R
import com.example.data.model.SecuritySettings
import com.example.system.PermissionHelper
import com.example.ui.lock.LockScreenActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AppLockMonitorService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_MONITOR"
        const val ACTION_STOP = "com.example.action.STOP_MONITOR"
        const val ACTION_LOCK_ALL_NOW = "com.example.action.LOCK_ALL_NOW"

        private const val CHANNEL_ID = "aegis_lock_monitor_channel"
        private const val NOTIFICATION_ID = 4109
        private const val POLL_INTERVAL_MS = 350L
        private const val LAUNCH_DEBOUNCE_MS = 650L

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, AppLockMonitorService::class.java).setAction(ACTION_START)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AppLockMonitorService::class.java).setAction(ACTION_STOP)
            runCatching {
                context.startService(intent)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitorJob: Job? = null

    @Volatile
    private var isScreenInteractive = true

    @Volatile
    private var lockedPackages: Set<String> = emptySet()

    @Volatile
    private var currentSettings: SecuritySettings = SecuritySettings()

    private var lastLaunchedPackage: String? = null
    private var lastLaunchedAtMs: Long = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val app = application as AegisLockApplication
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    app.relockEngine.onScreenOff(currentSettings.relockMode)
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractive = true
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = pm?.isInteractive ?: true

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        observeVaultState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as AegisLockApplication
        when (intent?.action) {
            ACTION_STOP -> {
                _isRunning.value = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_LOCK_ALL_NOW -> {
                app.relockEngine.lockAllNow()
                return START_STICKY
            }
        }

        val notification = buildNotification(lockedPackages.size, countSystemLocked(lockedPackages))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        _isRunning.value = true
        ensurePollingLoop()
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        runCatching { unregisterReceiver(screenReceiver) }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeVaultState() {
        val app = application as AegisLockApplication
        serviceScope.launch {
            combine(
                app.appLockRepository.effectiveLockedPackages,
                app.securityPrefsRepository.settings
            ) { packages, settings ->
                packages to settings
            }.collectLatest { (packages, settings) ->
                lockedPackages = packages
                currentSettings = settings
                updateNotification(packages.size, countSystemLocked(packages))
            }
        }
    }

    private fun ensurePollingLoop() {
        if (monitorJob?.isActive == true) return
        val app = application as AegisLockApplication
        monitorJob = serviceScope.launch {
            while (isActive) {
                if (isScreenInteractive &&
                    currentSettings.protectionEnabled &&
                    currentSettings.hasPin &&
                    lockedPackages.isNotEmpty() &&
                    PermissionHelper.hasUsageStatsPermission(this@AppLockMonitorService)
                ) {
                    val topPkg = detectForegroundPackage()
                    if (topPkg != null && topPkg != packageName) {
                        app.relockEngine.onForegroundAppChanged(
                            newPackage = topPkg,
                            selfPackage = packageName,
                            mode = currentSettings.relockMode
                        )
                        val shouldLock = app.relockEngine.shouldPromptLock(
                            packageName = topPkg,
                            effectiveLockedPackages = lockedPackages,
                            mode = currentSettings.relockMode,
                            timerMinutes = currentSettings.relockTimerMinutes
                        )
                        if (shouldLock) {
                            launchLockGate(topPkg)
                        }
                    }
                }
                delay(if (isScreenInteractive) POLL_INTERVAL_MS else 1500L)
            }
        }
    }

    private fun detectForegroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val endTime = System.currentTimeMillis()
        val beginTime = endTime - 2500L
        val events = runCatching { usm.queryEvents(beginTime, endTime) }.getOrNull() ?: return null

        val event = UsageEvents.Event()
        var latestPackage: String? = null
        var latestTimestamp = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isResumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (isResumed && event.timeStamp >= latestTimestamp) {
                latestTimestamp = event.timeStamp
                latestPackage = event.packageName
            }
        }
        return latestPackage
    }

    private fun launchLockGate(targetPackage: String) {
        val now = System.currentTimeMillis()
        if (targetPackage == lastLaunchedPackage && (now - lastLaunchedAtMs) < LAUNCH_DEBOUNCE_MS) {
            return
        }
        lastLaunchedPackage = targetPackage
        lastLaunchedAtMs = now

        val intent = LockScreenActivity.createIntent(
            context = this,
            targetPackage = targetPackage,
            isTestMode = false
        ).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }
        runCatching { startActivity(intent) }
    }

    private fun countSystemLocked(packages: Set<String>): Int {
        val scanner = (application as AegisLockApplication).installedAppsScanner
        return packages.count { scanner.isSystemPackageSync(it) }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(totalLocked: Int, systemLocked: Int) {
        if (!_isRunning.value) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(totalLocked, systemLocked))
    }

    private fun buildNotification(totalLocked: Int, systemLocked: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val lockAllIntent = Intent(this, AppLockMonitorService::class.java).setAction(ACTION_LOCK_ALL_NOW)
        val lockAllPending = PendingIntent.getService(
            this,
            1,
            lockAllIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text_count, totalLocked, systemLocked))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.action_lock_all_now), lockAllPending)
            .build()
    }
}
