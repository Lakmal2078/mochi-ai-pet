package com.mochipet

import com.mochipet.emotion.EmotionEngine
import com.mochipet.model.ActivityTrigger
import com.mochipet.model.EmotionProfile
import com.mochipet.model.PetEmotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmotionEngineTest {

    @Test
    fun timeDecayReducesHungerEnergyAndHappinessAfterHours() {
        val start = 1_000_000L
        val initial = EmotionProfile(
            happiness = 80,
            affection = 60,
            energy = 90,
            hunger = 80,
            calmness = 70,
            curiosity = 60,
            primaryEmotion = PetEmotion.HAPPY,
            lastInteractionAt = start,
        )
        val after8Hours = EmotionEngine.applyTimeDecay(initial, start + 8 * 3_600_000L)
        assertTrue(after8Hours.hunger < initial.hunger)
        assertTrue(after8Hours.energy < initial.energy)
        assertTrue(after8Hours.happiness < initial.happiness)
        assertTrue(after8Hours.hunger >= 10)
        assertTrue(after8Hours.energy >= 15)
    }

    @Test
    fun interactionsUpdateStatsAndPrimaryEmotionsWithinBounds() {
        val base = EmotionProfile(
            happiness = 70,
            affection = 60,
            energy = 50,
            hunger = 40,
            calmness = 55,
            curiosity = 60,
            primaryEmotion = PetEmotion.HAPPY,
            lastInteractionAt = 1000L,
        )

        val petted = EmotionEngine.applyInteraction(base, ActivityTrigger.PETTING, 2000L)
        assertEquals(PetEmotion.LOVE, petted.primaryEmotion)
        assertTrue(petted.affection > base.affection)

        val fed = EmotionEngine.applyInteraction(base, ActivityTrigger.FEED, 3000L)
        assertTrue(fed.hunger > base.hunger)
        assertTrue(fed.energy > base.energy)

        val shaken = EmotionEngine.applyInteraction(base.copy(calmness = 50), ActivityTrigger.SHAKE_DIZZY, 4000L)
        assertEquals(PetEmotion.ANGRY, shaken.primaryEmotion)
        assertTrue(shaken.calmness < 50)

        val slept = EmotionEngine.applyInteraction(base.copy(energy = 20), ActivityTrigger.SLEEP, 5000L)
        assertTrue(slept.energy >= 55)
    }

    @Test
    fun aiSentimentBlendsEmotionAndClampsAffectionDelta() {
        val base = EmotionProfile(affection = 98, happiness = 95, lastInteractionAt = 1000L)
        val loved = EmotionEngine.applyAiSentiment(base, "love", affectionDelta = 10, nowMs = 2000L)
        assertEquals(PetEmotion.LOVE, loved.primaryEmotion)
        assertEquals(100, loved.affection)
        assertEquals(100, loved.happiness)

        val sad = EmotionEngine.applyAiSentiment(base, "sad", affectionDelta = -2, nowMs = 3000L)
        assertEquals(PetEmotion.SAD, sad.primaryEmotion)
        assertTrue(sad.happiness < base.happiness)
    }
}
