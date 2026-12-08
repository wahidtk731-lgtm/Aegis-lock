package com.example.security

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class AegisDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return "Disabling Uninstall Protection allows Aegis Lock to be removed without your PIN."
    }
}
