package com.manul.lock

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.time.DayOfWeek
import java.time.LocalTime

@Entity(tableName = "weekly_schedules")
data class WeeklyScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val enabled: Boolean = false,
    val daysMask: Int,
    val appPolicy: String,
    val homeMode: String?,
    val presetId: Long?,
    @ColumnInfo(defaultValue = "0") val priority: Int = 0,
    @ColumnInfo(defaultValue = "0") val updatedAtMillis: Long = 0,
    @ColumnInfo(defaultValue = "''") val quickControls: String = "",
)

@Entity(
    tableName = "weekly_schedule_ranges",
    primaryKeys = ["scheduleId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = WeeklyScheduleEntity::class,
            parentColumns = ["id"],
            childColumns = ["scheduleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class WeeklyScheduleRangeEntity(
    val scheduleId: Long,
    val position: Int,
    val startMinute: Int,
    val endMinute: Int,
)

@Entity(
    tableName = "weekly_schedule_apps",
    primaryKeys = ["scheduleId", "packageName"],
    foreignKeys = [
        ForeignKey(
            entity = WeeklyScheduleEntity::class,
            parentColumns = ["id"],
            childColumns = ["scheduleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["packageName"])],
)
data class WeeklyScheduleAppEntity(
    val scheduleId: Long,
    val packageName: String,
    @ColumnInfo(defaultValue = "'SUSPEND'") val action: String = "SUSPEND",
)

@Entity(tableName = "automation_presets")
data class AutomationPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val packageNames: String = "",
    val appPolicy: String = "BLOCK_DURING_RANGE",
    val homeMode: String? = null,
    val userRestrictions: String = "",
    val enabled: Boolean = false,
)

@Entity(tableName = "daily_quotas")
data class DailyQuotaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val packageNames: String,
    val allowanceMinutes: Int,
    val enabled: Boolean = false,
)

@Entity(tableName = "geofence_zones")
data class GeofenceZoneEntity(
    @PrimaryKey val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float,
    val packageNames: String = "",
    val homeMode: String? = null,
    val presetId: Long? = null,
    val enabled: Boolean = false,
)

data class StoredWeeklySchedule(
    @Embedded val schedule: WeeklyScheduleEntity,
    @Relation(parentColumn = "id", entityColumn = "scheduleId")
    val ranges: List<WeeklyScheduleRangeEntity>,
    @Relation(parentColumn = "id", entityColumn = "scheduleId")
    val apps: List<WeeklyScheduleAppEntity>,
)

@Dao
abstract class WeeklyScheduleDao {
    @Transaction
    @Query("SELECT * FROM weekly_schedules ORDER BY id")
    abstract fun observeAll(): Flow<List<StoredWeeklySchedule>>

    @Transaction
    @Query("SELECT * FROM weekly_schedules ORDER BY id")
    abstract suspend fun getAll(): List<StoredWeeklySchedule>

    @Insert
    protected abstract suspend fun insert(schedule: WeeklyScheduleEntity): Long

    @Update
    protected abstract suspend fun update(schedule: WeeklyScheduleEntity): Int

    @Insert
    protected abstract suspend fun insertRanges(ranges: List<WeeklyScheduleRangeEntity>)

    @Insert
    protected abstract suspend fun insertApps(apps: List<WeeklyScheduleAppEntity>)

    @Query("DELETE FROM weekly_schedule_ranges WHERE scheduleId = :scheduleId")
    protected abstract suspend fun deleteRanges(scheduleId: Long)

    @Query("DELETE FROM weekly_schedule_apps WHERE scheduleId = :scheduleId")
    protected abstract suspend fun deleteApps(scheduleId: Long)

    @Query("DELETE FROM weekly_schedules WHERE id = :scheduleId")
    abstract suspend fun delete(scheduleId: Long)

    @Transaction
    open suspend fun save(
        schedule: WeeklyScheduleEntity,
        ranges: List<WeeklyScheduleRangeEntity>,
        apps: List<WeeklyScheduleAppEntity>,
    ): Long {
        require(schedule.daysMask and 0x7f.inv() == 0) { "Invalid weekday mask." }
        require(!schedule.enabled || (schedule.daysMask != 0 && ranges.isNotEmpty())) {
            "Enabled schedules require days and ranges."
        }
        require(ranges.all {
            it.startMinute in 0..1439 && it.endMinute in 0..1439 && it.startMinute != it.endMinute
        }) { "Invalid schedule range." }
        require(ranges.map { it.position }.distinct().size == ranges.size) { "Duplicate range position." }
        require(apps.all { it.packageName.isNotBlank() } && apps.map { it.packageName }.distinct().size == apps.size) {
            "Invalid or duplicate app."
        }
        require(apps.all { app -> ScheduledAppAction.values().any { it.name == app.action } }) {
            "Invalid scheduled app action."
        }
        require(schedule.priority in -1000..1000) { "Schedule priority must be between -1000 and 1000." }
        require(schedule.quickControls.split(',').filter(String::isNotBlank).all { value ->
            ScheduledQuickControl.values().any { it.name == value }
        }) { "Invalid scheduled quick control." }
        ScheduledAppPolicy.valueOf(schedule.appPolicy)
        schedule.homeMode?.let(ScheduledHomeMode::valueOf)
        val id = if (schedule.id == 0L) insert(schedule) else {
            check(update(schedule) == 1) { "Schedule no longer exists." }
            schedule.id
        }
        deleteRanges(id)
        deleteApps(id)
        insertRanges(ranges.map { it.copy(scheduleId = id) })
        insertApps(apps.map { it.copy(scheduleId = id) })
        return id
    }
}

@Dao
interface AutomationPresetDao {
    @Query("SELECT * FROM automation_presets ORDER BY id")
    fun observeAll(): Flow<List<AutomationPresetEntity>>

    @Insert
    suspend fun insert(preset: AutomationPresetEntity): Long

    @Update
    suspend fun update(preset: AutomationPresetEntity)

    @Query("DELETE FROM automation_presets WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM automation_presets WHERE id = :id")
    suspend fun get(id: Long): AutomationPresetEntity?
}

@Dao
interface DailyQuotaDao {
    @Query("SELECT * FROM daily_quotas ORDER BY id")
    fun observeAll(): Flow<List<DailyQuotaEntity>>

    @Query("SELECT * FROM daily_quotas ORDER BY id")
    suspend fun getAll(): List<DailyQuotaEntity>

    @Insert
    suspend fun insert(quota: DailyQuotaEntity): Long

    @Update
    suspend fun update(quota: DailyQuotaEntity)

    @Query("DELETE FROM daily_quotas WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface GeofenceZoneDao {
    @Query("SELECT * FROM geofence_zones ORDER BY name")
    fun observeAll(): Flow<List<GeofenceZoneEntity>>

    @Query("SELECT * FROM geofence_zones ORDER BY name")
    suspend fun getAll(): List<GeofenceZoneEntity>

    @Insert
    suspend fun insert(zone: GeofenceZoneEntity)

    @Update
    suspend fun update(zone: GeofenceZoneEntity)

    @Query("DELETE FROM geofence_zones WHERE id = :id")
    suspend fun delete(id: String)
}

internal fun StoredWeeklySchedule.toWeeklyScheduleRule(): WeeklyScheduleRule =
    WeeklyScheduleRule(
        id = schedule.id,
        enabled = schedule.enabled,
        days = DayOfWeek.values().filterTo(mutableSetOf()) { schedule.daysMask and (1 shl (it.value - 1)) != 0 },
        ranges = ranges.sortedBy { it.position }.map {
            WeeklyTimeRange(
                LocalTime.of(it.startMinute / 60, it.startMinute % 60),
                LocalTime.of(it.endMinute / 60, it.endMinute % 60),
            )
        },
        packages = apps.mapTo(mutableSetOf()) { it.packageName },
        appPolicy = ScheduledAppPolicy.valueOf(schedule.appPolicy),
        homeMode = schedule.homeMode?.let(ScheduledHomeMode::valueOf),
        presetId = schedule.presetId,
        priority = schedule.priority,
        updatedAtMillis = schedule.updatedAtMillis,
        appActions = apps.associate { it.packageName to ScheduledAppAction.valueOf(it.action) },
        quickControls = schedule.quickControls.split(',').filter(String::isNotBlank).toSet(),
    )
