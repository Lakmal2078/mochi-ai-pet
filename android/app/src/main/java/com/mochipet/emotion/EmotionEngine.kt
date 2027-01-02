package com.mochipet.emotion

import com.mochipet.model.ActivityTrigger
import com.mochipet.model.EmotionProfile
import com.mochipet.model.PetEmotion
import kotlin.math.floor

/**
 * Pure Kotlin multi-dimensional Emotion Engine.
 * Handles gentle time-based emotional decay, interaction deltas, and AI sentiment blending.
 */
object EmotionEngine {

    private const val HOUR_MS = 3_600_000L

    fun applyTimeDecay(profile: EmotionProfile, nowMs: Long): EmotionProfile {
        val elapsedMs = (nowMs - profile.lastInteractionAt).coerceAtLeast(0L)
        val hours = floor(elapsedMs.toDouble() / HOUR_MS.toDouble()).toInt().coerceAtMost(48)
        if (hours <= 0) return profile

        val nextHunger = (profile.hunger - hours * 4).coerceIn(10, 100)
        val nextEnergy = (profile.energy - hours * 2).coerceIn(15, 100)
        val neglectDrop = if (hours >= 4) (hours - 3) * 3 else 0
        val nextHappiness = (profile.happiness - neglectDrop).coerceIn(20, 100)
        val nextCalmness = (profile.calmness + hours * 2).coerceIn(20, 100)
        val nextCuriosity = (profile.curiosity + hours).coerceIn(25, 100)

        val updated = profile.copy(
            hunger = nextHunger,
            energy = nextEnergy,
            happiness = nextHappiness,
            calmness = nextCalmness,
            curiosity = nextCuriosity,
        )
        return updated.copy(primaryEmotion = resolvePrimaryEmotion(updated))
    }

    fun applyInteraction(
        profile: EmotionProfile,
        trigger: ActivityTrigger,
        nowMs: Long = System.currentTimeMillis(),
    ): EmotionProfile {
        var happiness = profile.happiness
        var affection = profile.affection
        var energy = profile.energy
        var hunger = profile.hunger
        var calmness = profile.calmness
        var curiosity = profile.curiosity
        var hint: PetEmotion? = null

        when (trigger) {
            ActivityTrigger.TAP -> {
                happiness += 3
                affection += 1
                curiosity += 4
                hint = PetEmotion.HAPPY
            }
            ActivityTrigger.PETTING -> {
                happiness += 8
                affection += 5
                calmness += 6
                hint = PetEmotion.LOVE
            }
            ActivityTrigger.DRAG -> {
                curiosity += 5
                calmness -= 3
                hint = PetEmotion.EXCITED
            }
            ActivityTrigger.SHAKE_DIZZY -> {
                calmness -= 18
                happiness -= 6
                energy -= 4
                hint = if (calmness < 45) PetEmotion.ANGRY else PetEmotion.DIZZY
            }
            ActivityTrigger.LONG_PRESS -> {
                curiosity += 6
                hint = PetEmotion.CURIOUS
            }
            ActivityTrigger.FEED -> {
                hunger += 28
                happiness += 10
                energy += 12
                affection += 4
                calmness += 5
                hint = PetEmotion.LOVE
            }
            ActivityTrigger.PLAY -> {
                happiness += 12
                affection += 5
                energy -= 8
                hunger -= 6
                curiosity += 8
                hint = PetEmotion.EXCITED
            }
            ActivityTrigger.WORK, ActivityTrigger.APP_CODING -> {
                curiosity += 10
                energy -= 4
                happiness += 4
                hint = PetEmotion.PROUD
            }
            ActivityTrigger.CELEBRATE -> {
                happiness += 12
                affection += 4
                hint = PetEmotion.EXCITED
            }
            ActivityTrigger.SLEEP -> {
                energy += 35
                calmness += 18
                happiness += 4
                hint = PetEmotion.SLEEPY
            }
            ActivityTrigger.CHARGING -> {
                energy += 18
                happiness += 5
                hint = PetEmotion.EXCITED
            }
            ActivityTrigger.LOW_BATTERY -> {
                energy -= 12
                happiness -= 6
                hint = PetEmotion.SAD
            }
            ActivityTrigger.NETWORK_OFFLINE -> {
                calmness -= 5
                happiness -= 4
                hint = PetEmotion.SAD
            }
            ActivityTrigger.NETWORK_ONLINE, ActivityTrigger.SCREEN_UNLOCK -> {
                happiness += 6
                curiosity += 5
                hint = PetEmotion.HAPPY
            }
            ActivityTrigger.MUSIC_PLAYING, ActivityTrigger.APP_MEDIA -> {
                happiness += 7
                calmness += 4
                hint = PetEmotion.EXCITED
            }
            ActivityTrigger.APP_GAMING -> {
                happiness += 6
                curiosity += 6
                hint = PetEmotion.EXCITED
            }
            ActivityTrigger.APP_MESSAGING -> {
                curiosity += 8
                hint = PetEmotion.CURIOUS
            }
            ActivityTrigger.APP_BROWSING -> {
                curiosity += 7
                hint = PetEmotion.CURIOUS
            }
            ActivityTrigger.APP_READING -> {
                calmness += 6
                curiosity += 5
                hint = PetEmotion.CALM
            }
            ActivityTrigger.UNPLUGGED -> {
                curiosity += 3
                hint = PetEmotion.HAPPY
            }
            ActivityTrigger.SPECIAL -> {
                happiness += 14
                affection += 6
                curiosity += 8
                hint = PetEmotion.EXCITED
            }
        }

        val clamped = EmotionProfile(
            happiness = happiness.coerceIn(0, 100),
            affection = affection.coerceIn(0, 100),
            energy = energy.coerceIn(5, 100),
            hunger = hunger.coerceIn(0, 100),
            calmness = calmness.coerceIn(0, 100),
            curiosity = curiosity.coerceIn(0, 100),
            primaryEmotion = profile.primaryEmotion,
            lastInteractionAt = nowMs,
        )
        return clamped.copy(primaryEmotion = resolvePrimaryEmotion(clamped, hint))
    }

    fun applyAiSentiment(
        profile: EmotionProfile,
        emotionKey: String?,
        affectionDelta: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): EmotionProfile {
        val aiEmotion = PetEmotion.fromKey(emotionKey)
        val safeAffDelta = affectionDelta.coerceIn(-5, 5)
        var happiness = profile.happiness
        var calmness = profile.calmness
        var curiosity = profile.curiosity

        when (aiEmotion) {
            PetEmotion.HAPPY -> happiness += 6
            PetEmotion.LOVE -> {
                happiness += 8
                calmness += 4
            }
            PetEmotion.EXCITED -> {
                happiness += 8
                curiosity += 5
            }
            PetEmotion.PROUD -> happiness += 7
            PetEmotion.CURIOUS -> curiosity += 8
            PetEmotion.CALM -> calmness += 8
            PetEmotion.SLEEPY -> calmness += 4
            PetEmotion.SAD -> happiness -= 8
            PetEmotion.ANGRY -> {
                calmness -= 12
                happiness -= 6
            }
            PetEmotion.DIZZY -> calmness -= 6
        }

        val clamped = profile.copy(
            happiness = happiness.coerceIn(0, 100),
            affection = (profile.affection + safeAffDelta).coerceIn(0, 100),
            calmness = calmness.coerceIn(0, 100),
            curiosity = curiosity.coerceIn(0, 100),
            primaryEmotion = aiEmotion,
            lastInteractionAt = nowMs,
        )
        return clamped
    }

    fun resolvePrimaryEmotion(profile: EmotionProfile, hint: PetEmotion? = null): PetEmotion {
        if (hint == PetEmotion.DIZZY || hint == PetEmotion.ANGRY) return hint
        if (profile.energy <= 22) return PetEmotion.SLEEPY
        if (profile.calmness <= 28) return PetEmotion.ANGRY
        if (profile.hunger <= 20 || profile.happiness <= 30) return PetEmotion.SAD
        if (hint != null) return hint
        return when {
            profile.affection >= 85 && profile.happiness >= 75 -> PetEmotion.LOVE
            profile.happiness >= 82 -> PetEmotion.EXCITED
            profile.curiosity >= 82 -> PetEmotion.CURIOUS
            profile.calmness >= 80 && profile.happiness >= 60 -> PetEmotion.CALM
            else -> PetEmotion.HAPPY
        }
    }
}
