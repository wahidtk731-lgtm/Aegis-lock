package com.example.system

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import com.example.R
import com.example.data.model.AppStealthMode
import com.example.data.model.PermissionSnapshot
import com.example.security.AegisDeviceAdminReceiver
import com.example.service.AppLockAccessibilityService

object PermissionHelper {

    const val LAUNCHER_ALIAS_CLASS = "com.example.LauncherAlias"
    const val CALCULATOR_ALIAS_CLASS = "com.example.CalculatorLauncherAlias"
    const val SYSTEM_UTILITY_ALIAS_CLASS = "com.example.SystemUtilityLauncherAlias"

    fun snapshot(context: Context): PermissionSnapshot {
        return PermissionSnapshot(
            isAccessibilityEnabled = isAccessibilityServiceEnabled(context),
            isDeviceAdminActive = isDeviceAdminActive(context),
            isBatteryUnrestricted = isBatteryOptimizationIgnored(context),
            stealthMode = getStealthMode(context)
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

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun getStealthMode(context: Context): AppStealthMode {
        val pm = context.packageManager
        val calcState = getAliasState(pm, context, CALCULATOR_ALIAS_CLASS)
        if (calcState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            return AppStealthMode.CALCULATOR
        }
        val sysState = getAliasState(pm, context, SYSTEM_UTILITY_ALIAS_CLASS)
        if (sysState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            return AppStealthMode.SYSTEM_UTILITY
        }
        val normalState = getAliasState(pm, context, LAUNCHER_ALIAS_CLASS)
        return if (normalState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            AppStealthMode.HIDDEN
        } else {
            AppStealthMode.NORMAL
        }
    }

    /**
     * Switches launcher identity atomically. Always enables the target alias FIRST before
     * disabling previous aliases so Android 10+ never sees zero active launcher entries
     * during a disguise swap (which would otherwise synthesize a fallback app icon).
     */
    fun setStealthMode(context: Context, mode: AppStealthMode) {
        val pm = context.packageManager
        val normal = ComponentName(context, LAUNCHER_ALIAS_CLASS)
        val calc = ComponentName(context, CALCULATOR_ALIAS_CLASS)
        val sysUtil = ComponentName(context, SYSTEM_UTILITY_ALIAS_CLASS)

        val targetToEnable = when (mode) {
            AppStealthMode.NORMAL -> normal
            AppStealthMode.CALCULATOR -> calc
            AppStealthMode.SYSTEM_UTILITY -> sysUtil
            AppStealthMode.HIDDEN -> null
        }

        if (targetToEnable != null) {
            setAliasEnabled(pm, targetToEnable, true)
        }

        listOf(normal, calc, sysUtil).forEach { component ->
            if (component != targetToEnable) {
                setAliasEnabled(pm, component, false)
            }
        }
    }

    private fun getAliasState(pm: PackageManager, context: Context, className: String): Int {
        return runCatching {
            pm.getComponentEnabledSetting(ComponentName(context, className))
        }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
    }

    private fun setAliasEnabled(pm: PackageManager, component: ComponentName, enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }

    fun createAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createAppBatterySettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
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
