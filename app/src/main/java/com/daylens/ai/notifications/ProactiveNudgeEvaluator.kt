package com.daylens.ai.notifications

import android.content.Context
import com.daylens.ai.data.collector.UsageStatsCollector
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.model.AppLanguage
import java.time.LocalDate
import java.time.LocalTime

/**
 * Evaluates proactive coaching nudge rules (distracting limit exceeded, late-night screen usage,
 * low steps by evening) with per-day deduplication so nudges are timely and never spammy.
 */
class ProactiveNudgeEvaluator(
    private val context: Context,
    private val db: DayLensDatabase,
    private val settingsRepository: SettingsRepository
) {
    private val prefs = context.applicationContext.getSharedPreferences("daylens_nudges_sent", Context.MODE_PRIVATE)

    suspend fun evaluateTodayNudges(
        today: LocalDate = LocalDate.now(),
        now: LocalTime = LocalTime.now()
    ) {
        val iso = today.toString()
        val settings = settingsRepository.current()
        val lang = settings.language
        val summary = db.dailySummaryDao().getByDate(iso) ?: return
        val snapshots = db.appUsageDao().getByDate(iso)
        val rulesMap = db.appUsageDao().getAllRules().associateBy { it.packageName }

        // 1. Global distracting screen-time limit exceeded
        val distractingMin = (summary.distractingScreenMs / 60_000L).toInt()
        if (distractingMin > settings.distractingLimitMinutes && markOnce("$iso:distracting_global")) {
            val (title, body) = when (lang) {
                AppLanguage.UZ -> "Chalg'ituvchi ekran limiti oshdi" to
                    "Bugun chalg'ituvchi ilovalarda ${distractingMin} daqiqa bo'ldingiz (limit: ${settings.distractingLimitMinutes} daq). Fokusga qaytamizmi?"
                AppLanguage.RU -> "Превышен лимит отвлекающих приложений" to
                    "Отвлекающее время сегодня: ${distractingMin} мин (лимит ${settings.distractingLimitMinutes} мин). Пора вернуться к фокусу."
                AppLanguage.EN -> "Distracting Screen Limit Exceeded" to
                    "You've spent ${distractingMin}m on distracting apps today (limit: ${settings.distractingLimitMinutes}m). Time for a focus reset."
            }
            NotificationHelper.showProactiveNudge(context, 71_001, title, body)
        }

        // 2. Per-app custom daily limit exceeded
        for (snap in snapshots) {
            val appLimit = rulesMap[snap.packageName]?.dailyLimitMinutes ?: 0
            val appMin = (snap.totalForegroundMs / 60_000L).toInt()
            if (appLimit > 0 && appMin > appLimit && markOnce("$iso:app:${snap.packageName}")) {
                val (title, body) = when (lang) {
                    AppLanguage.UZ -> "${snap.appLabel} limiti tugadi" to
                        "${snap.appLabel} ilovasida ${appMin} daqiqa (belgilangan limit: ${appLimit} daq)."
                    AppLanguage.RU -> "Лимит ${snap.appLabel} исчерпан" to
                        "В ${snap.appLabel} проведено ${appMin} мин из ${appLimit} мин."
                    AppLanguage.EN -> "${snap.appLabel} Limit Reached" to
                        "${appMin}m spent in ${snap.appLabel} today (limit: ${appLimit}m)."
                }
                NotificationHelper.showProactiveNudge(context, 71_100 + (snap.packageName.hashCode() and 0x7FF), title, body)
            }
        }

        // 3. Late-night screen time warning
        val lateMin = (summary.lateNightScreenMs / 60_000L).toInt()
        val inLateWindow = UsageStatsCollector.isLateNightHour(
            now.hour,
            settings.lateNightStartHour,
            settings.lateNightEndHour
        )
        if (inLateWindow && lateMin >= 15 && markOnce("$iso:late_night")) {
            val (title, body) = when (lang) {
                AppLanguage.UZ -> "Uyqu himoyasi eslatmasi" to
                    "Tungi oynada allaqachon ${lateMin} daqiqa ekran ishlatildi. Uyqu sifati ertangi 100 ballik natijangizga bevosita ta'sir qiladi."
                AppLanguage.RU -> "Защита сна" to
                    "Ночное экранное время уже ${lateMin} мин. Отложите телефон для качественного восстановления."
                AppLanguage.EN -> "Sleep Protection Warning" to
                    "You have ${lateMin}m of late-night screen time. Put the phone down to protect tomorrow's energy & score."
            }
            NotificationHelper.showProactiveNudge(context, 71_002, title, body)
        }

        // 4. Low steps by evening (after 18:30)
        val isEvening = now.hour > 18 || (now.hour == 18 && now.minute >= 30)
        if (isEvening && summary.steps in 1 until (settings.dailyStepGoal / 2) && markOnce("$iso:evening_steps")) {
            val (title, body) = when (lang) {
                AppLanguage.UZ -> "Kechki harakat vaqti" to
                    "Bugun ${summary.steps}/${settings.dailyStepGoal} qadam yurdingiz. 20 daqiqalik kechki sayr sog'liq balini oshiradi!"
                AppLanguage.RU -> "Вечерняя активность" to
                    "Сегодня пройдено ${summary.steps} из ${settings.dailyStepGoal} шагов. 20-минутная прогулка поднимет ваш балл здоровья!"
                AppLanguage.EN -> "Evening Movement Check" to
                    "You're at ${summary.steps}/${settings.dailyStepGoal} steps. A brisk 20-minute evening walk will boost your Health score!"
            }
            NotificationHelper.showProactiveNudge(context, 71_003, title, body)
        }
    }

    private fun markOnce(key: String): Boolean {
        if (prefs.getBoolean(key, false)) return false
        prefs.edit().putBoolean(key, true).apply()
        return true
    }
}
