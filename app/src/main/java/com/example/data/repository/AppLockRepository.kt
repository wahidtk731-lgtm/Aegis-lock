package com.example.data.repository

import com.example.data.local.AppLockDao
import com.example.data.local.LockedAppEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AppLockRepository(private val dao: AppLockDao) {

    val effectiveLockedPackages: Flow<Set<String>> = dao.observeLockedApps()
        .map { list -> list.map { it.packageName }.toSet() }

    suspend fun toggleAppLock(packageName: String, isSystemApp: Boolean, lock: Boolean) {
        if (lock) {
            dao.upsertLockedApp(
                LockedAppEntity(
                    packageName = packageName,
                    isSystemApp = isSystemApp
                )
            )
        } else {
            dao.deleteLockedApp(packageName)
        }
    }
}
