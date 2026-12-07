package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AppLockDao {
    @Query("SELECT * FROM locked_apps ORDER BY lockedAt DESC")
    fun observeLockedApps(): Flow<List<LockedAppEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLockedApp(entity: LockedAppEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLockedApps(entities: List<LockedAppEntity>)

    @Query("DELETE FROM locked_apps WHERE packageName = :packageName")
    suspend fun deleteLockedApp(packageName: String)

    @Transaction
    @Query("SELECT * FROM lock_profiles ORDER BY isSystemPreset DESC, createdAt ASC")
    fun observeProfilesWithPackages(): Flow<List<LockProfileWithPackages>>

    @Transaction
    @Query("SELECT * FROM lock_profiles WHERE isActive = 1 LIMIT 1")
    fun observeActiveProfileWithPackages(): Flow<LockProfileWithPackages?>

    @Query("SELECT COUNT(*) FROM lock_profiles")
    suspend fun getProfileCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfile(profile: LockProfileEntity): Long

    @Update
    suspend fun updateProfile(profile: LockProfileEntity)

    @Query("DELETE FROM lock_profiles WHERE id = :profileId")
    suspend fun deleteProfileById(profileId: Long)

    @Query("UPDATE lock_profiles SET isActive = 0")
    suspend fun deactivateAllProfiles()

    @Query("UPDATE lock_profiles SET isActive = 1 WHERE id = :profileId")
    suspend fun activateProfileById(profileId: Long)

    @Query("DELETE FROM profile_apps WHERE profileId = :profileId")
    suspend fun deleteAppsForProfile(profileId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfileApps(refs: List<ProfileAppCrossRef>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfileApp(ref: ProfileAppCrossRef)

    @Query("DELETE FROM profile_apps WHERE profileId = :profileId AND packageName = :packageName")
    suspend fun deleteProfileApp(profileId: Long, packageName: String)

    @Transaction
    suspend fun replaceProfileApps(profileId: Long, refs: List<ProfileAppCrossRef>) {
        deleteAppsForProfile(profileId)
        if (refs.isNotEmpty()) {
            insertProfileApps(refs)
        }
    }

    @Transaction
    suspend fun setActiveProfile(profileId: Long?) {
        deactivateAllProfiles()
        if (profileId != null) {
            activateProfileById(profileId)
        }
    }
}
