package com.example

import android.app.Application
import com.example.data.local.AppLockDatabase
import com.example.data.repository.AppLockRepository
import com.example.data.repository.LockBackgroundManager
import com.example.data.repository.SecurityPreferencesRepository
import com.example.security.PinSecurityManager
import com.example.security.RelockEngine
import com.example.system.InstalledAppsScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AegisLockApplication : Application() {

    lateinit var database: AppLockDatabase
        private set

    lateinit var appLockRepository: AppLockRepository
        private set

    lateinit var securityPrefsRepository: SecurityPreferencesRepository
        private set

    lateinit var lockBackgroundManager: LockBackgroundManager
        private set

    lateinit var pinSecurityManager: PinSecurityManager
        private set

    lateinit var relockEngine: RelockEngine
        private set

    lateinit var installedAppsScanner: InstalledAppsScanner
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        database = AppLockDatabase.getInstance(this)
        appLockRepository = AppLockRepository(database.appLockDao())
        securityPrefsRepository = SecurityPreferencesRepository(this)
        lockBackgroundManager = LockBackgroundManager(this)
        pinSecurityManager = PinSecurityManager(securityPrefsRepository)
        relockEngine = RelockEngine()
        installedAppsScanner = InstalledAppsScanner(this)

        appScope.launch {
            lockBackgroundManager.loadSavedWallpaper()
        }
    }
}
