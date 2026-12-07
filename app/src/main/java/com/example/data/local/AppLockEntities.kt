package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "locked_apps")
data class LockedAppEntity(
    @PrimaryKey val packageName: String,
    val isSystemApp: Boolean,
    val lockedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "lock_profiles")
data class LockProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val description: String,
    val iconKey: String,
    val isSystemPreset: Boolean = false,
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "profile_apps",
    primaryKeys = ["profileId", "packageName"],
    foreignKeys = [
        ForeignKey(
            entity = LockProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("profileId"), Index("packageName")]
)
data class ProfileAppCrossRef(
    val profileId: Long,
    val packageName: String
)

data class LockProfileWithPackages(
    @Embedded val profile: LockProfileEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "profileId"
    )
    val packages: List<ProfileAppCrossRef>
)
