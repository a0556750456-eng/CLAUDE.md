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
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@Entity(tableName = "weekly_schedules")
data class WeeklyScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val enabled: Boolean = false,
    val daysMask: Int,
    val appPolicy: String,
    @ColumnInfo(defaultValue = "'HIDE'") val appAction: String = "HIDE",
    val homeMode: String?,
    val presetId: Long?,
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
data class WeeklyScheduleAppEntity(val scheduleId: Long, val packageName: String)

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
    // Optional daily enforcement window. Off = quota applies all day.
    @ColumnInfo(defaultValue = "0") val windowEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "480") val windowStartMinute: Int = 8 * 60,
    @ColumnInfo(defaultValue = "1200") val windowEndMinute: Int = 20 * 60,
)

/** True when [time] is inside the quota's optional enforcement window. */
internal fun DailyQuotaEntity.isWithinWindow(time: LocalTime): Boolean {
    if (!windowEnabled) return true
    val minute = time.hour * 60 + time.minute
    return if (windowStartMinute < windowEndMinute) {
        minute in windowStartMinute until windowEndMinute
    } else {
        // Overnight window, e.g. 22:00-07:00.
        minute >= windowStartMinute || minute < windowEndMinute
    }
}

/** Next start/end of the quota window after [now], or null. */
internal fun DailyQuotaEntity.nextWindowBoundary(now: Instant, zoneId: ZoneId): Instant? {
    if (!enabled || !windowEnabled) return null
    val today = now.atZone(zoneId).toLocalDate()
    return listOf(today, today.plusDays(1))
        .flatMap { date -> listOf(windowStartMinute, windowEndMinute).map { minute ->
            date.atTime(minute / 60, minute % 60).atZone(zoneId).toInstant()
        } }
        .filter { it.isAfter(now) }
        .minOrNull()
}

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
    // Optional daily active-hours window. Off (the default) means the
    // zone applies whenever the device is inside it, at any hour.
    @ColumnInfo(defaultValue = "0") val activeHoursEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "1320") val activeStartMinute: Int = 22 * 60,
    @ColumnInfo(defaultValue = "420") val activeEndMinute: Int = 7 * 60,
    // One location "schedule" can contain several places (rows sharing
    // a groupId) and several active-hour ranges, exactly like a weekly
    // schedule contains several time ranges. activeRanges encodes
    // "start-end,start-end" in minutes; the legacy single-window fields
    // above mirror the first range for older readers.
    @ColumnInfo(defaultValue = "''") val groupId: String = "",
    @ColumnInfo(defaultValue = "''") val activeRanges: String = "",
    // Same two choices as weekly schedules: closed inside the zone
    // (hide/temporary suspension), or open inside it -- a permit only,
    // silent outside. Defaults keep block + suspension.
    @ColumnInfo(defaultValue = "'BLOCK_DURING_RANGE'") val appPolicy: String = "BLOCK_DURING_RANGE",
    @ColumnInfo(defaultValue = "'DISABLE'") val appAction: String = "DISABLE",
    // Days the zone applies, same mask as weekly schedules
    // (bit day.value-1). Default 127 = every day, as before.
    @ColumnInfo(defaultValue = "127") val daysMask: Int = 127,
)

/** Group identity of a zone row; legacy rows are their own group. */
internal val GeofenceZoneEntity.effectiveGroupId: String
    get() = groupId.ifBlank { id }

/**
 * Radius actually used: at least 500 m, only ever enlarged above it.
 * A legacy/imported smaller radius is raised, never honoured.
 */
internal val GeofenceZoneEntity.effectiveRadiusMeters: Float
    get() = ZoneRadiusPolicy.normalize(radiusMeters)

/** All active-hour ranges of the zone (legacy single window fallback). */
internal fun GeofenceZoneEntity.parsedActiveRanges(): List<Pair<Int, Int>> {
    val parsed = activeRanges.split(',')
        .mapNotNull { part ->
            val bits = part.trim().split('-')
            if (bits.size != 2) return@mapNotNull null
            val start = bits[0].toIntOrNull() ?: return@mapNotNull null
            val end = bits[1].toIntOrNull() ?: return@mapNotNull null
            if (start in 0..1439 && end in 0..1439 && (start != end || start == 0)) start to end else null
        }
        .distinct()
    return parsed.ifEmpty { listOf(activeStartMinute to activeEndMinute) }
}

internal fun encodeActiveRanges(ranges: List<Pair<Int, Int>>): String =
    ranges.joinToString(",") { "${it.first}-${it.second}" }

/** Days selected for the zone; an empty/legacy mask means every day. */
internal fun GeofenceZoneEntity.activeDays(): Set<DayOfWeek> {
    val mask = daysMask and 127
    if (mask == 0) return DayOfWeek.values().toSet()
    return DayOfWeek.values().filterTo(mutableSetOf()) { mask and (1 shl (it.value - 1)) != 0 }
}

/**
 * True when the zone applies at [dateTime]: selected day (like weekly
 * schedules) and, when active hours are on, inside a range. An overnight
 * range belongs to its start day, so Monday 22:00-07:00 still applies
 * Tuesday 02:00.
 */
internal fun GeofenceZoneEntity.isActiveAt(dateTime: java.time.ZonedDateTime): Boolean {
    val days = activeDays()
    if (!activeHoursEnabled) return dateTime.dayOfWeek in days
    val minute = dateTime.hour * 60 + dateTime.minute
    return parsedActiveRanges().any { (start, end) ->
        when {
            start < end -> dateTime.dayOfWeek in days && minute in start until end
            minute >= start -> dateTime.dayOfWeek in days
            minute < end -> dateTime.minusDays(1).dayOfWeek in days
            else -> false
        }
    }
}

/**
 * True when this place's condition is met right now: enabled, proven
 * inside ([activeZoneIds] holds only GPS-proven entries, kept through
 * UNKNOWN), and inside its active days/hours. Only then does the zone
 * govern, block or permit; otherwise it waits silently.
 */
internal fun GeofenceZoneEntity.isConditionMetAt(
    activeZoneIds: Set<String>,
    dateTime: java.time.ZonedDateTime,
): Boolean = enabled && id in activeZoneIds && isActiveAt(dateTime)

/** Next moment the zone's day/hours state may change after [now]. */
internal fun GeofenceZoneEntity.nextActiveHoursBoundary(now: Instant, zoneId: ZoneId): Instant? {
    if (!enabled) return null
    val today = now.atZone(zoneId).toLocalDate()
    val boundaries = if (activeHoursEnabled) {
        parsedActiveRanges().flatMap { listOf(it.first, it.second) }.distinct() + 0
    } else {
        listOf(0)
    }
    return (0L..8L)
        .flatMap { offset ->
            boundaries.map { minute ->
                today.plusDays(offset)
                    .atTime(minute / 60, minute % 60).atZone(zoneId).toInstant()
            }
        }
        .filter { it.isAfter(now) }
        .minOrNull()
}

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
            it.startMinute in 0..1439 && it.endMinute in 0..1439 &&
                (it.startMinute != it.endMinute || it.startMinute == 0)
        }) { "Invalid schedule range." }
        require(ranges.map { it.position }.distinct().size == ranges.size) { "Duplicate range position." }
        require(apps.all { it.packageName.isNotBlank() } && apps.map { it.packageName }.distinct().size == apps.size) {
            "Invalid or duplicate app."
        }
        ScheduledAppPolicy.valueOf(schedule.appPolicy)
        ScheduledAppAction.valueOf(schedule.appAction)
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
abstract class GeofenceZoneDao {
    @Query("SELECT * FROM geofence_zones ORDER BY name")
    abstract fun observeAll(): Flow<List<GeofenceZoneEntity>>

    @Query("SELECT * FROM geofence_zones ORDER BY name")
    abstract suspend fun getAll(): List<GeofenceZoneEntity>

    @Insert
    abstract suspend fun insert(zone: GeofenceZoneEntity)

    @Insert
    protected abstract suspend fun insertAll(zones: List<GeofenceZoneEntity>)

    @Update
    abstract suspend fun update(zone: GeofenceZoneEntity)

    @Query("DELETE FROM geofence_zones WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("DELETE FROM geofence_zones WHERE groupId = :groupId OR (groupId = '' AND id = :groupId)")
    protected abstract suspend fun deleteGroupRows(groupId: String)

    /** Replace a whole location group (all its places) atomically. */
    @Transaction
    open suspend fun saveGroup(groupId: String, zones: List<GeofenceZoneEntity>) {
        require(zones.isNotEmpty()) { "A location zone needs at least one place." }
        require(zones.all { it.effectiveGroupId == groupId }) { "Zone rows must share one group." }
        deleteGroupRows(groupId)
        insertAll(zones)
    }

    @Transaction
    open suspend fun deleteGroup(groupId: String) = deleteGroupRows(groupId)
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
        appAction = ScheduledAppAction.valueOf(schedule.appAction),
        homeMode = schedule.homeMode?.let(ScheduledHomeMode::valueOf),
        presetId = schedule.presetId,
    )
