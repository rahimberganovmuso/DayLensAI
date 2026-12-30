package com.daylens.ai.data.collector

import android.content.pm.ApplicationInfo
import com.daylens.ai.domain.model.AppCategory

object AppClassifier {

    private val DISTRACTING_KEYWORDS = listOf(
        "instagram", "tiktok", "musically", "zhiliaoapp", "youtube", "reddit",
        "twitter", "x.android", "facebook", "fb.katana", "snapchat", "netflix",
        "twitch", "pinterest", "9gag", "threads", "brawl", "pubg", "clash",
        "roblox", "genshin", "freefire", "reels", "shorts"
    )

    private val PRODUCTIVE_KEYWORDS = listOf(
        "anki", "notion", "obsidian", "github", "gitlab", "leetcode", "coursera",
        "udemy", "duolingo", "docs", "sheets", "slides", "drive", "calendar",
        "keep", "todoist", "ticktick", "chatgpt", "openai", "claude", "gemini",
        "termux", "kindle", "readera", "acrobat", "office", "word", "excel",
        "powerpoint", "forest", "pomodoro", "daylens", "canvas", "moodle"
    )

    private val IGNORED_SYSTEM_PACKAGES = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.honeyboard",
        "com.google.android.permissioncontroller",
        "com.android.settings"
    )

    fun shouldIgnoreSystemPackage(packageName: String, launcherPackages: Set<String>): Boolean {
        if (packageName in IGNORED_SYSTEM_PACKAGES) return true
        if (packageName in launcherPackages) return true
        return false
    }

    fun guessCategory(
        packageName: String,
        appLabel: String,
        androidAppCategory: Int = ApplicationInfo.CATEGORY_UNDEFINED
    ): AppCategory {
        val haystack = "${packageName.lowercase()} ${appLabel.lowercase()}"
        if (PRODUCTIVE_KEYWORDS.any { haystack.contains(it) }) {
            return AppCategory.PRODUCTIVE
        }
        if (DISTRACTING_KEYWORDS.any { haystack.contains(it) }) {
            return AppCategory.DISTRACTING
        }
        return when (androidAppCategory) {
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> AppCategory.PRODUCTIVE
            ApplicationInfo.CATEGORY_GAME,
            ApplicationInfo.CATEGORY_SOCIAL,
            ApplicationInfo.CATEGORY_VIDEO -> AppCategory.DISTRACTING
            else -> AppCategory.NEUTRAL
        }
    }
}
