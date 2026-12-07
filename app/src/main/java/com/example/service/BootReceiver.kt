package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.AegisLockApplication
import com.example.system.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val app = context.applicationContext as? AegisLockApplication
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = app.securityPrefsRepository.settings.first()
                if (settings.protectionEnabled &&
                    settings.hasPin &&
                    PermissionHelper.hasUsageStatsPermission(context)
                ) {
                    AppLockMonitorService.start(context)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
