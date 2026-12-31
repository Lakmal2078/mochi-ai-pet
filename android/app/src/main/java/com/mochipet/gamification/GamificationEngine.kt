package com.mochipet.gamification

import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class BadgeDef(
    val id: String,
    val title: String,
    val description: String,
    val emoji: String,
)

enum class GamificationAction(val baseXp: Int) {
    CHAT(12),
    VOICE_CHAT(18),
    FEED(12),
    PLAY(15),
    PET(8),
    WORK(14),
    SLEEP(10),
    CELEBRATE(10),
    MEMORY_LEARNED(25),
    SWITCH_PACK(6),
    DAILY_CHECK_IN(30),
}

data class LevelProgress(
    val level: Int,
    val currentLevelXp: Int,
    val xpForNextLevel: Int,
    val fraction: Float,
)

data class GamificationReward(
    val updatedState: PetState,
    val xpGained: Int,
    val leveledUp: Boolean,
    val newLevel: Int,
    val evolvedStage: PetGrowthStage?,
    val newlyUnlockedBadges: List<BadgeDef>,
    val streakBonusXp: Int,
)

/**
 * Pure Kotlin XP, Levels, Daily Streaks, Achievement Badges, and Pet Growth Engine.
 */
object GamificationEngine {

    val BADGE_CATALOG: List<BadgeDef> = listOf(
        BadgeDef("first_chat", "First Hello", "Started your first conversation with Mochi", "💬"),
        BadgeDef("voice_friend", "Voice Pal", "Talked with Mochi using voice interaction", "🎙️"),
        BadgeDef("memory_keeper", "Memory Keeper", "Taught Mochi 3 or more personal memories", "🧠"),
        BadgeDef("care_master", "Loving Caretaker", "Reached 80+ affection with your companion", "💖"),
        BadgeDef("streak_3", "3-Day Bond", "Visited Mochi 3 days in a row", "🔥"),
        BadgeDef("streak_7", "Weekly Bestie", "Kept a 7-day companion streak", "🏆"),
        BadgeDef("pack_explorer", "Pack Explorer", "Tried switching to another companion pack", "🐾"),
        BadgeDef("level_5", "Rising Star", "Grew your companion to Level 5", "🌟"),
    )

    private val badgeById = BADGE_CATALOG.associateBy { it.id }

    fun badgeForId(id: String): BadgeDef? = badgeById[id]

    /**
     * Cumulative XP needed to reach [level] (level 1 starts at 0 XP).
     */
    fun totalXpForLevel(level: Int): Int {
        if (level <= 1) return 0
        var sum = 0
        for (lvl in 1 until level) {
            sum += xpSpanForLevel(lvl)
        }
        return sum
    }

    /**
     * XP span needed to advance from [level] to [level] + 1.
     */
    fun xpSpanForLevel(level: Int): Int {
        val safe = level.coerceAtLeast(1)
        return 100 * safe + 25 * (safe - 1) * (safe - 1)
    }

    fun levelForTotalXp(totalXp: Int): Int {
        val safeXp = totalXp.coerceAtLeast(0)
        var lvl = 1
        while (lvl < 50 && safeXp >= totalXpForLevel(lvl + 1)) {
            lvl++
        }
        return lvl
    }

    fun progressWithinLevel(totalXp: Int): LevelProgress {
        val safeXp = totalXp.coerceAtLeast(0)
        val lvl = levelForTotalXp(safeXp)
        val floorXp = totalXpForLevel(lvl)
        val span = xpSpanForLevel(lvl).coerceAtLeast(1)
        val inside = (safeXp - floorXp).coerceIn(0, span)
        return LevelProgress(
            level = lvl,
            currentLevelXp = inside,
            xpForNextLevel = span,
            fraction = (inside.toFloat() / span.toFloat()).coerceIn(0f, 1f),
        )
    }

    fun currentIsoDate(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Calendar.getInstance().time)
    }

    fun applyAction(
        state: PetState,
        action: GamificationAction,
        totalMemoriesCount: Int = 0,
        todayIsoDate: String = currentIsoDate(),
    ): GamificationReward {
        var streakDays = state.streakDays.coerceAtLeast(1)
        var lastDate = state.lastCheckInDate
        var streakBonus = 0

        if (todayIsoDate.isNotBlank() && lastDate != todayIsoDate) {
            streakDays = when {
                lastDate.isBlank() -> 1
                isYesterday(lastDate, todayIsoDate) -> (streakDays + 1).coerceAtMost(365)
                else -> 1
            }
            lastDate = todayIsoDate
            streakBonus = (10 + streakDays * 5).coerceAtMost(60)
        }

        val xpGain = action.baseXp + streakBonus
        val newXp = (state.xp + xpGain).coerceAtMost(1_000_000)
        val newLevel = levelForTotalXp(newXp)
        val leveledUp = newLevel > state.level
        val newStage = PetGrowthStage.forLevel(newLevel)
        val evolvedStage = if (newStage != state.growthStage) newStage else null

        val unlocked = state.unlockedBadges.toMutableSet()
        val newlyUnlocked = mutableListOf<BadgeDef>()

        fun unlock(id: String) {
            if (unlocked.size < 32 && unlocked.add(id)) {
                badgeById[id]?.let { newlyUnlocked.add(it) }
            }
        }

        if (action == GamificationAction.CHAT || action == GamificationAction.VOICE_CHAT) {
            unlock("first_chat")
        }
        if (action == GamificationAction.VOICE_CHAT) {
            unlock("voice_friend")
        }
        if (totalMemoriesCount >= 3 || (action == GamificationAction.MEMORY_LEARNED && totalMemoriesCount >= 2)) {
            unlock("memory_keeper")
        }
        if (state.affection >= 80 || state.emotions.affection >= 80) {
            unlock("care_master")
        }
        if (streakDays >= 3) unlock("streak_3")
        if (streakDays >= 7) unlock("streak_7")
        if (action == GamificationAction.SWITCH_PACK) unlock("pack_explorer")
        if (newLevel >= 5) unlock("level_5")

        val updated = state.copy(
            xp = newXp,
            level = newLevel,
            growthStage = newStage,
            streakDays = streakDays,
            lastCheckInDate = lastDate,
            unlockedBadges = unlocked.toList().sorted(),
        )

        return GamificationReward(
            updatedState = updated,
            xpGained = xpGain,
            leveledUp = leveledUp,
            newLevel = newLevel,
            evolvedStage = evolvedStage,
            newlyUnlockedBadges = newlyUnlocked,
            streakBonusXp = streakBonus,
        )
    }

    internal fun isYesterday(previousIso: String, todayIso: String): Boolean {
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
            val prevDate = fmt.parse(previousIso) ?: return false
            val currDate = fmt.parse(todayIso) ?: return false
            val cal = Calendar.getInstance().apply {
                time = currDate
                add(Calendar.DAY_OF_YEAR, -1)
            }
            fmt.format(cal.time) == fmt.format(prevDate)
        }.getOrDefault(false)
    }
}
