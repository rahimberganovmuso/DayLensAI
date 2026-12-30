package com.daylens.ai.data.collector

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.daylens.ai.data.local.HealthSnapshotDao
import com.daylens.ai.data.local.HealthSnapshotEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

data class HealthConnectStatus(
    val sdkStatus: Int,
    val isAvailable: Boolean,
    val needsProviderUpdate: Boolean,
    val grantedPermissions: Set<String>,
    val requiredPermissions: Set<String>
) {
    val allGranted: Boolean
        get() = isAvailable && grantedPermissions.containsAll(requiredPermissions)

    val anyGranted: Boolean
        get() = isAvailable && grantedPermissions.any { it in requiredPermissions }
}

class HealthConnectCollector(
    private val context: Context,
    private val healthSnapshotDao: HealthSnapshotDao
) {

    suspend fun checkStatus(): HealthConnectStatus = withContext(Dispatchers.IO) {
        val status = runCatching {
            HealthConnectClient.getSdkStatus(context, PROVIDER_PACKAGE)
        }.getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)

        if (status != HealthConnectClient.SDK_AVAILABLE) {
            return@withContext HealthConnectStatus(
                sdkStatus = status,
                isAvailable = false,
                needsProviderUpdate = status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED,
                grantedPermissions = emptySet(),
                requiredPermissions = ALL_READ_PERMISSIONS
            )
        }

        val granted = runCatching {
            HealthConnectClient.getOrCreate(context)
                .permissionController
                .getGrantedPermissions()
        }.getOrDefault(emptySet())

        HealthConnectStatus(
            sdkStatus = status,
            isAvailable = true,
            needsProviderUpdate = false,
            grantedPermissions = granted,
            requiredPermissions = ALL_READ_PERMISSIONS
        )
    }

    suspend fun collectDayHealth(date: LocalDate): HealthSnapshotEntity? = withContext(Dispatchers.IO) {
        val status = checkStatus()
        if (!status.isAvailable || !status.anyGranted) {
            return@withContext healthSnapshotDao.getByDate(date.toString())
        }

        val client = runCatching { HealthConnectClient.getOrCreate(context) }.getOrNull()
            ?: return@withContext healthSnapshotDao.getByDate(date.toString())

        val zone = ZoneId.systemDefault()
        val dayStart = date.atStartOfDay(zone).toInstant()
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
        val granted = status.grantedPermissions
        val sources = mutableSetOf<String>()

        var steps = 0
        if (PERM_READ_STEPS in granted) {
            steps = runCatching {
                val agg = client.aggregate(
                    AggregateRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd)
                    )
                )
                (agg[StepsRecord.COUNT_TOTAL] ?: 0L).toInt()
            }.getOrDefault(0)
            sources += "steps"
        }

        var activeCalories = 0
        if (PERM_READ_CALORIES in granted) {
            activeCalories = runCatching {
                val agg = client.aggregate(
                    AggregateRequest(
                        metrics = setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd)
                    )
                )
                agg[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories?.toInt() ?: 0
            }.getOrDefault(0)
            sources += "calories"
        }

        var sleepMinutes = 0
        if (PERM_READ_SLEEP in granted) {
            // Query sleep sessions starting up to 12h before start of day and ending within the day
            val sleepQueryStart = date.minusDays(1).atTime(16, 0).atZone(zone).toInstant()
            val sleepQueryEnd = date.atTime(18, 0).atZone(zone).toInstant()
            sleepMinutes = runCatching {
                val response = client.readRecords(
                    ReadRecordsRequest(
                        recordType = SleepSessionRecord::class,
                        timeRangeFilter = TimeRangeFilter.between(sleepQueryStart, sleepQueryEnd)
                    )
                )
                response.records
                    .filter {
                        val endDate = it.endTime.atZone(zone).toLocalDate()
                        endDate == date
                    }
                    .sumOf { Duration.between(it.startTime, it.endTime).toMinutes().toInt().coerceAtLeast(0) }
            }.getOrDefault(0)
            sources += "sleep"
        }

        var workoutCount = 0
        var workoutMinutes = 0
        if (PERM_READ_EXERCISE in granted) {
            runCatching {
                val response = client.readRecords(
                    ReadRecordsRequest(
                        recordType = ExerciseSessionRecord::class,
                        timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd)
                    )
                )
                workoutCount = response.records.size
                workoutMinutes = response.records.sumOf {
                    Duration.between(it.startTime, it.endTime).toMinutes().toInt().coerceAtLeast(0)
                }
            }
            sources += "exercise"
        }

        var avgHr = 0
        var minHr = 0
        var maxHr = 0
        if (PERM_READ_HEART_RATE in granted) {
            runCatching {
                val agg = client.aggregate(
                    AggregateRequest(
                        metrics = setOf(
                            HeartRateRecord.BPM_AVG,
                            HeartRateRecord.BPM_MIN,
                            HeartRateRecord.BPM_MAX
                        ),
                        timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd)
                    )
                )
                avgHr = (agg[HeartRateRecord.BPM_AVG] ?: 0L).toInt()
                minHr = (agg[HeartRateRecord.BPM_MIN] ?: 0L).toInt()
                maxHr = (agg[HeartRateRecord.BPM_MAX] ?: 0L).toInt()
            }
            sources += "heart_rate"
        }

        val activeMinutes = if (workoutMinutes > 0) {
            workoutMinutes
        } else {
            (steps / 110).coerceAtMost(180)
        }

        val snapshot = HealthSnapshotEntity(
            date = date.toString(),
            steps = steps,
            activeCalories = activeCalories,
            activeMinutes = activeMinutes,
            sleepMinutes = sleepMinutes,
            workoutCount = workoutCount,
            workoutMinutes = workoutMinutes,
            avgHeartRate = avgHr,
            minHeartRate = minHr,
            maxHeartRate = maxHr,
            sourceSummary = sources.joinToString(",")
        )
        healthSnapshotDao.upsert(snapshot)
        snapshot
    }

    companion object {
        const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"

        val PERM_READ_STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        val PERM_READ_CALORIES = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
        val PERM_READ_EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val PERM_READ_SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)
        val PERM_READ_HEART_RATE = HealthPermission.getReadPermission(HeartRateRecord::class)

        val ALL_READ_PERMISSIONS = setOf(
            PERM_READ_STEPS,
            PERM_READ_CALORIES,
            PERM_READ_EXERCISE,
            PERM_READ_SLEEP,
            PERM_READ_HEART_RATE
        )
    }
}
