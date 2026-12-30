package com.daylens.ai.data.drive

import com.daylens.ai.domain.model.ReportPeriodType
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields

/**
 * Deterministic Google Drive folder hierarchy and report file naming rules:
 * - DayLensAI/Reports/YYYY/Daily/   -> YYYY-MM-DD_report.{pdf,md,json}
 * - DayLensAI/Reports/YYYY/Weekly/  -> YYYY-Www_report.{pdf,md,json}
 * - DayLensAI/Reports/YYYY/Monthly/ -> YYYY-MM_report.{pdf,md,json}
 * - DayLensAI/Reports/YYYY/Yearly/  -> YYYY_report.{pdf,md,json}
 * - DayLensAI/Backups/              -> daylens_backup_v1_YYYY-MM-DD.json
 */
object DrivePathBuilder {

    const val ROOT_FOLDER = "DayLensAI"
    const val REPORTS_SUBFOLDER = "Reports"
    const val BACKUPS_FOLDER_PATH = "DayLensAI/Backups"

    fun periodKeyForDaily(date: LocalDate): String = date.toString() // YYYY-MM-DD

    fun periodKeyForIsoWeek(dateInWeek: LocalDate): String {
        val isoFields = WeekFields.ISO
        val weekYear = dateInWeek.get(isoFields.weekBasedYear())
        val weekNum = dateInWeek.get(isoFields.weekOfWeekBasedYear())
        return "%04d-W%02d".format(weekYear, weekNum)
    }

    fun periodKeyForMonthly(yearMonth: YearMonth): String =
        "%04d-%02d".format(yearMonth.year, yearMonth.monthValue)

    fun periodKeyForYearly(year: Int): String = "%04d".format(year)

    fun extractYearFromPeriodKey(periodType: ReportPeriodType, periodKey: String): Int {
        val yearPrefix = periodKey.take(4).toIntOrNull()
        if (yearPrefix != null && yearPrefix in 1970..2100) return yearPrefix
        return LocalDate.now().year
    }

    fun reportDriveFolderPath(periodType: ReportPeriodType, periodKey: String): String {
        val year = extractYearFromPeriodKey(periodType, periodKey)
        return "$ROOT_FOLDER/$REPORTS_SUBFOLDER/${"%04d".format(year)}/${periodType.folderName}"
    }

    fun reportBaseFileName(periodKey: String): String = "${periodKey}_report"

    fun reportRemoteFileName(periodKey: String, extension: String): String {
        val ext = extension.trim().trimStart('.')
        return "${reportBaseFileName(periodKey)}.$ext"
    }

    fun backupRemoteFileName(date: LocalDate): String = "daylens_backup_v1_${date}.json"

    fun splitFolderSegments(folderPath: String): List<String> =
        folderPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
}
