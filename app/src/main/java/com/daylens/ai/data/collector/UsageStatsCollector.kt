package com.daylens.ai.data.collector

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.daylens.ai.data.local.AppCategoryRuleEntity
import com.daylens.ai.data.local.AppUsageDao
import com.daylens.ai.data.local.AppUsageSnapshotEntity
import com.daylens.ai.domain.model.AppCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

data class DayUsageCollectionResult(
    val date: String,
    val permissionGranted: Boolean,
    val totalScreenTimeMs: Long = 0L,
    val productiveScreenMs: Long = 0L,
    val neutralScreenMs: Long = 0L,
    val distractingScreenMs: Long = 0L,
    val lateNightScreenMs: Long = 0L,
    val unlockCount: Int = 0,
    val peakDistractingHour: Int = -1,
    val snapshots: List<AppUsageSnapshotEntity> = emptyList()
)

class UsageStatsCollector(
    private val context: Context,
    private val appUsageDao: AppUsageDao
) {

    suspend fun seedInstalledLauncherApps() = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val existing = appUsageDao.getAllRules().associateBy { it.packageName }
        val launcherPkgs = resolveLauncherPackages(pm)
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(mainIntent, 0)
        val newRules = mutableListOf<AppCategoryRuleEntity>()

        for (ri in activities) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || AppClassifier.shouldIgnoreSystemPackage(pkg, launcherPkgs)) continue
            if (existing.containsKey(pkg)) continue

            val appInfo = ri.activityInfo.applicationInfo
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg)
            val guessed = AppClassifier.guessCategory(pkg, label, appInfo.category)
            newRules += AppCategoryRuleEntity(
                packageName = pkg,
                appLabel = label,
                category = guessed.name,
                dailyLimitMinutes = 0,
                isUserOverride = false
            )
        }
        if (newRules.isNotEmpty()) {
            appUsageDao.upsertRules(newRules)
        }
    }

    suspend fun collectDayUsage(
        date: LocalDate,
        lateNightStartHour: Int = 23,
        lateNightEndHour: Int = 6
    ): DayUsageCollectionResult = withContext(Dispatchers.IO) {
        val isoDate = date.toString()
        if (!PermissionsHelper.hasUsageStatsPermission(context)) {
            return@withContext DayUsageCollectionResult(
                date = isoDate,
                permissionGranted = false
            )
        }

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return@withContext DayUsageCollectionResult(date = isoDate, permissionGranted = false)

        val zone = ZoneId.systemDefault()
        val dayStartMs = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val rawDayEndMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val nowMs = System.currentTimeMillis()
        val dayEndMs = if (date == LocalDate.now(zone)) min(rawDayEndMs, nowMs) else rawDayEndMs
        if (dayEndMs <= dayStartMs) {
            return@withContext DayUsageCollectionResult(date = isoDate, permissionGranted = true)
        }

        val pm = context.packageManager
        val launcherPkgs = resolveLauncherPackages(pm)
        val rulesMap = appUsageDao.getAllRules().associateBy { it.packageName }.toMutableMap()

        data class MutablePkgStats(
            var totalMs: Long = 0L,
            var lateNightMs: Long = 0L,
            var sessions: Int = 0,
            val hourlyMs: LongArray = LongArray(24)
        )

        val statsByPkg = mutableMapOf<String, MutablePkgStats>()
        val activeStartByPkg = mutableMapOf<String, Long>()
        var unlocks = 0
        var hasForegroundEvent = false

        val usageEvents = usm.queryEvents(dayStartMs, dayEndMs)
        val event = UsageEvents.Event()

        fun closeInterval(pkg: String, startMs: Long, endMs: Long) {
            val clampedStart = max(dayStartMs, startMs)
            val clampedEnd = min(dayEndMs, endMs)
            val duration = clampedEnd - clampedStart
            if (duration < 500L) return
            if (AppClassifier.shouldIgnoreSystemPackage(pkg, launcherPkgs)) return

            val entry = statsByPkg.getOrPut(pkg) { MutablePkgStats() }
            entry.totalMs += duration
            distributeAcrossHours(
                startMs = clampedStart,
                endMs = clampedEnd,
                zone = zone,
                lateStartHour = lateNightStartHour,
                lateEndHour = lateNightEndHour,
                hourlyBucket = entry.hourlyMs,
                onLateNightMs = { entry.lateNightMs += it }
            )
        }

        while (usageEvents != null && usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val ts = event.timeStamp

            when (event.eventType) {
                UsageEvents.Event.KEYGUARD_HIDDEN -> {
                    unlocks++
                }
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    hasForegroundEvent = true
                    if (!activeStartByPkg.containsKey(pkg)) {
                        activeStartByPkg[pkg] = ts
                        if (!AppClassifier.shouldIgnoreSystemPackage(pkg, launcherPkgs)) {
                            statsByPkg.getOrPut(pkg) { MutablePkgStats() }.sessions++
                        }
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val start = activeStartByPkg.remove(pkg)
                    if (start != null && ts > start) {
                        closeInterval(pkg, start, ts)
                    }
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.DEVICE_SHUTDOWN -> {
                    val currentlyOpen = activeStartByPkg.toMap()
                    activeStartByPkg.clear()
                    for ((openPkg, openStart) in currentlyOpen) {
                        if (ts > openStart) closeInterval(openPkg, openStart, ts)
                    }
                }
            }
        }

        // Close any still-foreground apps at dayEndMs
        for ((openPkg, openStart) in activeStartByPkg) {
            if (dayEndMs > openStart) {
                closeInterval(openPkg, openStart, dayEndMs)
            }
        }

        // Fallback to daily aggregated UsageStats if raw events were purged by OS (e.g. >7 days ago)
        if (!hasForegroundEvent) {
            val aggList = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, dayStartMs, dayEndMs).orEmpty()
            for (u in aggList) {
                val pkg = u.packageName ?: continue
                val fg = u.totalTimeInForeground
                if (fg < 5_000L || AppClassifier.shouldIgnoreSystemPackage(pkg, launcherPkgs)) continue
                val entry = statsByPkg.getOrPut(pkg) { MutablePkgStats() }
                entry.totalMs = max(entry.totalMs, fg)
                entry.sessions = max(entry.sessions, 1)
            }
        }

        val newRules = mutableListOf<AppCategoryRuleEntity>()
        val distractingByHour = LongArray(24)
        var totalScreenMs = 0L
        var productiveMs = 0L
        var neutralMs = 0L
        var distractingMs = 0L
        var lateNightTotalMs = 0L

        val snapshots = statsByPkg.entries
            .filter { it.value.totalMs >= 5_000L && it.key != context.packageName }
            .map { (pkg, data) ->
                val appInfo: ApplicationInfo? = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                val label = appInfo?.let {
                    runCatching { pm.getApplicationLabel(it).toString() }.getOrNull()
                } ?: rulesMap[pkg]?.appLabel ?: pkg.substringAfterLast('.')

                val rule = rulesMap[pkg] ?: run {
                    val guessed = AppClassifier.guessCategory(
                        pkg,
                        label,
                        appInfo?.category ?: ApplicationInfo.CATEGORY_UNDEFINED
                    )
                    AppCategoryRuleEntity(
                        packageName = pkg,
                        appLabel = label,
                        category = guessed.name,
                        dailyLimitMinutes = 0,
                        isUserOverride = false
                    ).also {
                        rulesMap[pkg] = it
                        newRules += it
                    }
                }

                val category = AppCategory.fromString(rule.category)
                totalScreenMs += data.totalMs
                lateNightTotalMs += data.lateNightMs
                when (category) {
                    AppCategory.PRODUCTIVE -> productiveMs += data.totalMs
                    AppCategory.NEUTRAL -> neutralMs += data.totalMs
                    AppCategory.DISTRACTING -> {
                        distractingMs += data.totalMs
                        for (h in 0..23) distractingByHour[h] += data.hourlyMs[h]
                    }
                }

                val peakAppHour = data.hourlyMs.indices.maxByOrNull { data.hourlyMs[it] }
                    ?.takeIf { data.hourlyMs[it] > 0L } ?: -1

                AppUsageSnapshotEntity(
                    date = isoDate,
                    packageName = pkg,
                    appLabel = label,
                    category = category.name,
                    totalForegroundMs = data.totalMs,
                    lateNightMs = data.lateNightMs,
                    sessionCount = max(1, data.sessions),
                    peakHour = peakAppHour
                )
            }
            .sortedByDescending { it.totalForegroundMs }

        if (newRules.isNotEmpty()) {
            appUsageDao.upsertRules(newRules)
        }
        appUsageDao.clearDate(isoDate)
        if (snapshots.isNotEmpty()) {
            appUsageDao.upsertAll(snapshots)
        }

        val peakDistractingHour = distractingByHour.indices.maxByOrNull { distractingByHour[it] }
            ?.takeIf { distractingByHour[it] > 0L } ?: -1

        val approxUnlocks = if (unlocks > 0) unlocks else snapshots.sumOf { it.sessionCount }.coerceAtMost(250)

        DayUsageCollectionResult(
            date = isoDate,
            permissionGranted = true,
            totalScreenTimeMs = totalScreenMs,
            productiveScreenMs = productiveMs,
            neutralScreenMs = neutralMs,
            distractingScreenMs = distractingMs,
            lateNightScreenMs = lateNightTotalMs,
            unlockCount = approxUnlocks,
            peakDistractingHour = peakDistractingHour,
            snapshots = snapshots
        )
    }

    private fun resolveLauncherPackages(pm: PackageManager): Set<String> {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return pm.queryIntentActivities(homeIntent, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }

    private fun distributeAcrossHours(
        startMs: Long,
        endMs: Long,
        zone: ZoneId,
        lateStartHour: Int,
        lateEndHour: Int,
        hourlyBucket: LongArray,
        onLateNightMs: (Long) -> Unit
    ) {
        var cursor = startMs
        while (cursor < endMs) {
            val zdt = Instant.ofEpochMilli(cursor).atZone(zone)
            val hour = zdt.hour
            val nextHourStart = zdt.plusHours(1).withMinute(0).withSecond(0).withNano(0)
                .toInstant().toEpochMilli()
            val sliceEnd = min(endMs, max(cursor + 1L, nextHourStart))
            val sliceMs = sliceEnd - cursor
            if (sliceMs > 0) {
                hourlyBucket[hour] += sliceMs
                if (isLateNightHour(hour, lateStartHour, lateEndHour)) {
                    onLateNightMs(sliceMs)
                }
            }
            cursor = sliceEnd
        }
    }

    companion object {
        fun isLateNightHour(hour: Int, startHour: Int, endHour: Int): Boolean {
            return if (startHour == endHour) {
                false
            } else if (startHour > endHour) {
                // Wraps across midnight e.g. 23:00 -> 06:00
                hour >= startHour || hour < endHour
            } else {
                hour in startHour until endHour
            }
        }
    }
}
