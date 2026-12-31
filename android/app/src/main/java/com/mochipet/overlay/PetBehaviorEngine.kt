package com.mochipet.overlay

import com.mochipet.model.PetAction
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetState

enum class AutonomousBehavior {
    ROAMING,
    NAPPING,
    PLAYING,
    SNACKING,
    SEEKING_ATTENTION,
    CELEBRATING,
    SULKING,
    IDLE,
}

data class BehaviorDecision(
    val behavior: AutonomousBehavior,
    val action: PetAction,
    val bubble: String?,
    val durationTicks: Int = 22,
)

/**
 * Pure Kotlin autonomous behavior state machine for the companion.
 * Drives natural roaming, napping, hunger reminders, playful hops, and attention-seeking bubbles.
 * All speech bubbles emitted here are strictly in English.
 */
object PetBehaviorEngine {

    private const val NEGLECT_THRESHOLD_MS = 20 * 60_000L

    fun decideNextBehavior(
        state: PetState,
        hourOfDay: Int,
        idleMs: Long,
        seed: Int = 0,
    ): BehaviorDecision {
        val emotions = state.emotions
        val name = state.petName.ifBlank { "Mochi" }

        // 1. Very low energy or late night -> nap
        if (emotions.energy <= 24 || (hourOfDay in 0..4 && emotions.energy <= 50)) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.NAPPING,
                action = PetAction.IDLE,
                bubble = pick(
                    listOf(
                        "Yawn... Time for a cozy power nap 💤",
                        "Getting sleepy... Let's rest for a bit 🌙",
                    ),
                    seed,
                ),
                durationTicks = 30,
            )
        }

        // 2. Hungry -> ask for snack
        if (emotions.hunger <= 25) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.SNACKING,
                action = PetAction.NEEDS_INPUT,
                bubble = pick(
                    listOf(
                        "My tummy is rumbling... Snack time? 🍙",
                        "Hey! Could I get a little treat? 🍪",
                    ),
                    seed,
                ),
                durationTicks = 26,
            )
        }

        // 3. Angry / grumpy -> cool down
        if (emotions.primaryEmotion == PetEmotion.ANGRY) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.SULKING,
                action = PetAction.BLOCKED,
                bubble = "Hmph! Give me gentle head pats to make up 😤",
                durationTicks = 24,
            )
        }

        // 4. Lonely / sad or idle for a while -> seek attention
        if (emotions.primaryEmotion == PetEmotion.SAD || idleMs >= NEGLECT_THRESHOLD_MS) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.SEEKING_ATTENTION,
                action = PetAction.WAVE,
                bubble = pick(
                    listOf(
                        "Hey! $name misses you! Double-tap to chat 💖",
                        "Just checking in on you! How's your day going? ✨",
                    ),
                    seed,
                ),
                durationTicks = 26,
            )
        }

        // 5. High excitement or love -> playful hop / celebration
        if (emotions.primaryEmotion == PetEmotion.EXCITED || emotions.primaryEmotion == PetEmotion.LOVE) {
            val celebrate = seed % 2 == 0
            return BehaviorDecision(
                behavior = if (celebrate) AutonomousBehavior.CELEBRATING else AutonomousBehavior.PLAYING,
                action = if (celebrate) PetAction.READY else PetAction.JUMP,
                bubble = pick(
                    listOf(
                        "Feeling awesome right now! Let's do something fun! ✨",
                        "Yay~ So glad to hang out with you! 💖",
                    ),
                    seed,
                ),
                durationTicks = 22,
            )
        }

        // 6. Curious -> curious glance or roam
        if (emotions.curiosity >= 75 && seed % 3 == 0) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.PLAYING,
                action = PetAction.JUMP,
                bubble = "Ooh, what are we working on next? ✨",
                durationTicks = 20,
            )
        }

        // 7. Default calm roaming without spamming bubbles
        return BehaviorDecision(
            behavior = AutonomousBehavior.ROAMING,
            action = PetAction.WALK_RIGHT,
            bubble = null,
            durationTicks = 18,
        )
    }

    private fun pick(options: List<String>, seed: Int): String {
        val idx = ((seed % options.size) + options.size) % options.size
        return options[idx]
    }
}
