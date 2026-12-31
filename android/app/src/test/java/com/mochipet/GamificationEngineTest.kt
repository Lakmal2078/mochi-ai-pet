package com.mochipet

import com.mochipet.gamification.GamificationAction
import com.mochipet.gamification.GamificationEngine
import com.mochipet.model.PetGrowthStage
import com.mochipet.model.PetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GamificationEngineTest {

    @Test
    fun xpCurveAndGrowthStagesAdvanceMonotonically() {
        assertEquals(1, GamificationEngine.levelForTotalXp(0))
        assertEquals(PetGrowthStage.HATCHLING, PetGrowthStage.forLevel(1))
        assertEquals(PetGrowthStage.PLAYFUL, PetGrowthStage.forLevel(3))
        assertEquals(PetGrowthStage.COMPANION, PetGrowthStage.forLevel(6))
        assertEquals(PetGrowthStage.SOULMATE, PetGrowthStage.forLevel(10))

        val xpForLv2 = GamificationEngine.totalXpForLevel(2)
        assertEquals(2, GamificationEngine.levelForTotalXp(xpForLv2))
        val prog = GamificationEngine.progressWithinLevel(xpForLv2 + 25)
        assertEquals(2, prog.level)
        assertEquals(25, prog.currentLevelXp)
        assertTrue(prog.fraction > 0f && prog.fraction < 1f)
    }

    @Test
    fun dailyStreaksIncrementConsecutivelyAndResetAfterGap() {
        assertTrue(GamificationEngine.isYesterday("2026-12-30", "2026-12-31"))
        assertFalse(GamificationEngine.isYesterday("2026-12-28", "2026-12-31"))

        val day1 = GamificationEngine.applyAction(
            state = PetState(xp = 0, level = 1, streakDays = 1, lastCheckInDate = ""),
            action = GamificationAction.CHAT,
            todayIsoDate = "2026-12-29",
        )
        assertEquals(1, day1.updatedState.streakDays)
        assertTrue(day1.streakBonusXp > 0)
        assertTrue("first_chat" in day1.updatedState.unlockedBadges)

        val day2 = GamificationEngine.applyAction(
            state = day1.updatedState,
            action = GamificationAction.VOICE_CHAT,
            todayIsoDate = "2026-12-30",
        )
        assertEquals(2, day2.updatedState.streakDays)
        assertTrue("voice_friend" in day2.updatedState.unlockedBadges)

        val day3 = GamificationEngine.applyAction(
            state = day2.updatedState,
            action = GamificationAction.FEED,
            todayIsoDate = "2026-12-31",
        )
        assertEquals(3, day3.updatedState.streakDays)
        assertTrue("streak_3" in day3.updatedState.unlockedBadges)

        // Skipping days resets streak back to 1
        val afterGap = GamificationEngine.applyAction(
            state = day3.updatedState,
            action = GamificationAction.PET,
            todayIsoDate = "2027-01-05",
        )
        assertEquals(1, afterGap.updatedState.streakDays)
    }

    @Test
    fun levelUpTriggersGrowthEvolutionAndLevelBadge() {
        val nearLevel3 = GamificationEngine.totalXpForLevel(3) - 5
        val state = PetState(xp = nearLevel3, level = 2, growthStage = PetGrowthStage.HATCHLING, lastCheckInDate = "2026-12-31")
        val reward = GamificationEngine.applyAction(
            state = state,
            action = GamificationAction.MEMORY_LEARNED,
            totalMemoriesCount = 3,
            todayIsoDate = "2026-12-31",
        )
        assertTrue(reward.leveledUp)
        assertEquals(3, reward.newLevel)
        assertNotNull(reward.evolvedStage)
        assertEquals(PetGrowthStage.PLAYFUL, reward.evolvedStage)
        assertTrue("memory_keeper" in reward.updatedState.unlockedBadges)
    }
}
