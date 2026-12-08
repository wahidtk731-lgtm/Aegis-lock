package com.example.system

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.text.TextUtils
import com.example.R
import com.example.data.model.PermissionSnapshot
import com.example.security.AegisDeviceAdminReceiver
import com.example.service.AppLockAccessibilityService

object PermissionHelper {

    private const val LAUNCHER_ALIAS_CLASS = "com.example.LauncherAlias"

    fun snapshot(context: Context): PermissionSnapshot {
        return PermissionSnapshot(
            isAccessibilityEnabled = isAccessibilityServiceEnabled(context),
            isDeviceAdminActive = isDeviceAdminActive(context),
            isLauncherIconHidden = isLauncherIconHidden(context)
        )
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (AppLockAccessibilityService.isConnected.value) return true
        val expected = ComponentName(context, AppLockAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val flattened = splitter.next()
            val candidate = ComponentName.unflattenFromString(flattened)
            if (candidate == expected) return true
        }
        return false
    }

    fun isDeviceAdminActive(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        val admin = ComponentName(context, AegisDeviceAdminReceiver::class.java)
        return dpm.isAdminActive(admin)
    }

    fun isLauncherIconHidden(context: Context): Boolean {
        val alias = ComponentName(context, LAUNCHER_ALIAS_CLASS)
        val state = runCatching {
            context.packageManager.getComponentEnabledSetting(alias)
        }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    fun setLauncherIconHidden(context: Context, hidden: Boolean) {
        val alias = ComponentName(context, LAUNCHER_ALIAS_CLASS)
        val newState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                alias,
                newState,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    fun createAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createEnableDeviceAdminIntent(context: Context): Intent {
        val admin = ComponentName(context, AegisDeviceAdminReceiver::class.java)
        return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                context.getString(R.string.device_admin_explanation)
            )
        }
    }

    fun disableDeviceAdmin(context: Context) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        val admin = ComponentName(context, AegisDeviceAdminReceiver::class.java)
        runCatching { dpm.removeActiveAdmin(admin) }
    }
}
