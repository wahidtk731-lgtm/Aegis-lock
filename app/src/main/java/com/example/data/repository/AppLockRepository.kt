package com.example.data.repository

import com.example.data.local.AppLockDao
import com.example.data.local.LockProfileEntity
import com.example.data.local.LockedAppEntity
import com.example.data.local.ProfileAppCrossRef
import com.example.data.model.InstalledAppInfo
import com.example.data.model.ProfileWithApps
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class AppLockRepository(private val dao: AppLockDao) {

    val manualLockedApps: Flow<List<LockedAppEntity>> = dao.observeLockedApps()

    val profiles: Flow<List<ProfileWithApps>> = dao.observeProfilesWithPackages().map { list ->
        list.map { item ->
            ProfileWithApps(
                profile = item.profile,
                packageNames = item.packages.map { it.packageName }.toSet()
            )
        }
    }

    val activeProfile: Flow<ProfileWithApps?> = dao.observeActiveProfileWithPackages().map { item ->
        item?.let {
            ProfileWithApps(
                profile = it.profile,
                packageNames = it.packages.map { ref -> ref.packageName }.toSet()
            )
        }
    }

    /**
     * When a Quick Lock Profile is active, its package set drives protection.
     * Otherwise, the user's manual locked apps list drives protection.
     */
    val effectiveLockedPackages: Flow<Set<String>> = combine(
        manualLockedApps,
        activeProfile
    ) { manual, active ->
        active?.packageNames ?: manual.map { it.packageName }.toSet()
    }

    suspend fun toggleAppLock(packageName: String, isSystemApp: Boolean, lock: Boolean) {
        val currentActive = activeProfile.first()
        if (currentActive != null) {
            if (lock) {
                dao.insertProfileApp(
                    ProfileAppCrossRef(
                        profileId = currentActive.profile.id,
                        packageName = packageName
                    )
                )
            } else {
                dao.deleteProfileApp(currentActive.profile.id, packageName)
            }
        } else {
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

    suspend fun lockMultipleApps(apps: List<InstalledAppInfo>) {
        val currentActive = activeProfile.first()
        if (currentActive != null) {
            val refs = apps.map {
                ProfileAppCrossRef(profileId = currentActive.profile.id, packageName = it.packageName)
            }
            dao.insertProfileApps(refs)
        } else {
            val entities = apps.map {
                LockedAppEntity(packageName = it.packageName, isSystemApp = it.isSystemApp)
            }
            dao.upsertLockedApps(entities)
        }
    }

    suspend fun activateProfile(profileId: Long?) {
        dao.setActiveProfile(profileId)
    }

    suspend fun saveProfile(
        existingId: Long?,
        name: String,
        description: String,
        iconKey: String,
        packageNames: Set<String>
    ): Long {
        val cleanName = name.trim()
        val cleanDesc = description.trim()
        val profileId = if (existingId == null || existingId == 0L) {
            dao.insertProfile(
                LockProfileEntity(
                    name = cleanName,
                    description = cleanDesc,
                    iconKey = iconKey,
                    isSystemPreset = false,
                    isActive = false
                )
            )
        } else {
            val existing = profiles.first().firstOrNull { it.profile.id == existingId }?.profile
            if (existing != null) {
                dao.updateProfile(
                    existing.copy(
                        name = cleanName,
                        description = cleanDesc,
                        iconKey = iconKey
                    )
                )
            }
            existingId
        }
        val refs = packageNames.map { pkg ->
            ProfileAppCrossRef(profileId = profileId, packageName = pkg)
        }
        dao.replaceProfileApps(profileId, refs)
        return profileId
    }

    suspend fun deleteProfile(profileId: Long) {
        dao.deleteProfileById(profileId)
    }

    suspend fun seedStarterProfilesIfEmpty(installedApps: List<InstalledAppInfo>) {
        if (dao.getProfileCount() > 0 || installedApps.isEmpty()) return

        val systemEssentials = installedApps.filter { it.isSystemEssential }.map { it.packageName }
        val systemFallback = if (systemEssentials.isNotEmpty()) {
            systemEssentials
        } else {
            installedApps.filter { it.isSystemApp }.take(6).map { it.packageName }
        }

        val personalKeywords = listOf(
            "message", "mms", "sms", "mail", "gmail", "photo", "gallery",
            "contact", "dialer", "whatsapp", "telegram", "signal", "instagram",
            "snapchat", "messenger", "settings", "documentsui", "files"
        )
        val guestPackages = installedApps.filter { app ->
            val target = "${app.packageName} ${app.label}".lowercase()
            app.isSystemEssential || personalKeywords.any { target.contains(it) }
        }.map { it.packageName }.ifEmpty { systemFallback }

        val distractionKeywords = listOf(
            "youtube", "tiktok", "instagram", "facebook", "twitter", "reddit",
            "netflix", "twitch", "game", "play.games", "music", "spotify", "snapchat"
        )
        val workPackages = installedApps.filter { app ->
            val target = "${app.packageName} ${app.label}".lowercase()
            distractionKeywords.any { target.contains(it) }
        }.map { it.packageName }.ifEmpty {
            installedApps.filter { !it.isSystemApp }.take(5).map { it.packageName }
        }

        val systemGuardId = dao.insertProfile(
            LockProfileEntity(
                name = "System Guard",
                description = "Protects Settings, Package Installer, Files, and core system apps.",
                iconKey = "system",
                isSystemPreset = true,
                isActive = false
            )
        )
        dao.replaceProfileApps(
            systemGuardId,
            systemFallback.distinct().map { ProfileAppCrossRef(systemGuardId, it) }
        )

        val guestId = dao.insertProfile(
            LockProfileEntity(
                name = "Guest Mode",
                description = "Guards chats, photos, contacts, and Android Settings before sharing your phone.",
                iconKey = "guest",
                isSystemPreset = true,
                isActive = false
            )
        )
        dao.replaceProfileApps(
            guestId,
            guestPackages.distinct().map { ProfileAppCrossRef(guestId, it) }
        )

        val workId = dao.insertProfile(
            LockProfileEntity(
                name = "Work Focus",
                description = "Locks distracting social, streaming, and entertainment apps during deep work.",
                iconKey = "work",
                isSystemPreset = true,
                isActive = false
            )
        )
        dao.replaceProfileApps(
            workId,
            workPackages.distinct().map { ProfileAppCrossRef(workId, it) }
        )

        // Pre-lock top system essentials in manual list so protection is immediately meaningful
        if (systemEssentials.isNotEmpty()) {
            val defaultManualLocks = installedApps
                .filter { it.packageName in systemEssentials.take(3) }
                .map { LockedAppEntity(packageName = it.packageName, isSystemApp = it.isSystemApp) }
            dao.upsertLockedApps(defaultManualLocks)
        }
    }
}
