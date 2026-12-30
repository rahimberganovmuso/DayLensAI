package com.daylens.ai.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Formatters {
    private val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun formatDurationMs(ms: Long): String {
        val totalMinutes = (ms / 60_000L).toInt().coerceAtLeast(0)
        return formatMinutes(totalMinutes)
    }

    fun formatMinutes(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val hrs = m / 60
        val rem = m % 60
        return when {
            hrs > 0 && rem > 0 -> "${hrs}h ${rem}m"
            hrs > 0 -> "${hrs}h"
            else -> "${rem}m"
        }
    }

    fun formatEpochTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime().format(HH_MM)
    }
}
