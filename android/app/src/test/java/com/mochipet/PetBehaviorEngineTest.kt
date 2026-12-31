package com.mochipet

import com.mochipet.model.EmotionProfile
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetState
import com.mochipet.overlay.AutonomousBehavior
import com.mochipet.overlay.PetBehaviorEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class PetBehaviorEngineTest {

    @Test
    fun selectsNaturalAutonomousBehaviorsAndStrictEnglishBubbles() {
        val sleepyState = PetState(
            emotions = EmotionProfile(energy = 18, hunger = 80, happiness = 70, primaryEmotion = PetEmotion.SLEEPY),
        )
        val nap = PetBehaviorEngine.decideNextBehavior(sleepyState, hourOfDay = 15, idleMs = 1000L)
        assertEquals(AutonomousBehavior.NAPPING, nap.behavior)
        assertNotNull(nap.bubble)
        assertFalse(nap.bubble!!.any { it in '\u0D80'..'\u0DFF' })

        val hungryState = PetState(
            emotions = EmotionProfile(energy = 80, hunger = 20, happiness = 60, primaryEmotion = PetEmotion.SAD),
        )
        val snack = PetBehaviorEngine.decideNextBehavior(hungryState, hourOfDay = 12, idleMs = 1000L)
        assertEquals(AutonomousBehavior.SNACKING, snack.behavior)
        assertNotNull(snack.bubble)
        assertFalse(snack.bubble!!.any { it in '\u0D80'..'\u0DFF' })

        val grumpyState = PetState(
            emotions = EmotionProfile(energy = 80, hunger = 80, calmness = 20, primaryEmotion = PetEmotion.ANGRY),
        )
        val sulk = PetBehaviorEngine.decideNextBehavior(grumpyState, hourOfDay = 14, idleMs = 1000L)
        assertEquals(AutonomousBehavior.SULKING, sulk.behavior)

        val lonelyState = PetState(
            emotions = EmotionProfile(energy = 80, hunger = 80, happiness = 65, primaryEmotion = PetEmotion.HAPPY),
        )
        val attention = PetBehaviorEngine.decideNextBehavior(lonelyState, hourOfDay = 14, idleMs = 30 * 60_000L)
        assertEquals(AutonomousBehavior.SEEKING_ATTENTION, attention.behavior)
        assertNotNull(attention.bubble)
        assertFalse(attention.bubble!!.any { it in '\u0D80'..'\u0DFF' })

        val excitedState = PetState(
            emotions = EmotionProfile(energy = 90, hunger = 90, happiness = 95, primaryEmotion = PetEmotion.EXCITED),
        )
        val party = PetBehaviorEngine.decideNextBehavior(excitedState, hourOfDay = 16, idleMs = 5000L, seed = 0)
        assertEquals(AutonomousBehavior.CELEBRATING, party.behavior)
    }
}
