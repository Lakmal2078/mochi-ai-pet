package com.mochipet.overlay

import com.mochipet.model.ExtendedAnimState
import com.mochipet.model.PetAction
import com.mochipet.model.PetEmotion
import com.mochipet.model.PetPackManifest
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
 * Reads every pet's unique personality lines and action choreography so no two companions
 * behave or speak identically.
 */
object PetBehaviorEngine {

    private const val NEGLECT_THRESHOLD_MS = 20 * 60_000L

    fun decideNextBehavior(
        state: PetState,
        hourOfDay: Int,
        idleMs: Long,
        seed: Int = 0,
    ): BehaviorDecision {
        return decideNextBehavior(
            state = state,
            pack = PetPackManifest(id = state.activePetId, displayName = state.petName, shortName = state.petName),
            hourOfDay = hourOfDay,
            idleMs = idleMs,
            seed = seed,
        )
    }

    fun decideNextBehavior(
        state: PetState,
        pack: PetPackManifest,
        hourOfDay: Int,
        idleMs: Long,
        seed: Int = 0,
    ): BehaviorDecision {
        val emotions = state.emotions
        val p = pack.personality
        val a = pack.actions

        fun parseAction(name: String, fallback: PetAction): PetAction =
            runCatching { PetAction.valueOf(name.trim().uppercase()) }.getOrDefault(fallback)

        // 1. Very low energy or late night -> nap
        if (emotions.energy <= 24 || (hourOfDay in 0..4 && emotions.energy <= 50)) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.NAPPING,
                action = parseAction(a.sleep, PetAction.IDLE),
                bubble = p.pick(p.napping, seed),
                durationTicks = 30,
            )
        }

        // 2. Hungry -> ask for pet's favorite snack
        if (emotions.hunger <= 25) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.SNACKING,
                action = PetAction.NEEDS_INPUT,
                bubble = p.pick(p.hungry, seed),
                durationTicks = 26,
            )
        }

        // 3. Angry / grumpy -> pet-specific sulk
        if (emotions.primaryEmotion == PetEmotion.ANGRY) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.SULKING,
                action = PetAction.BLOCKED,
                bubble = p.pick(p.sulking, seed),
                durationTicks = 24,
            )
        }

        // 4. Lonely / sad or idle for a while -> pet-specific attention seek
        if (emotions.primaryEmotion == PetEmotion.SAD || idleMs >= NEGLECT_THRESHOLD_MS) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.SEEKING_ATTENTION,
                action = parseAction(a.tap, PetAction.WAVE),
                bubble = p.pick(p.attention, seed),
                durationTicks = 26,
            )
        }

        // 5. High excitement or love -> pet-specific celebration or signature skill
        if (emotions.primaryEmotion == PetEmotion.EXCITED || emotions.primaryEmotion == PetEmotion.LOVE) {
            val celebrate = seed % 2 == 0
            return BehaviorDecision(
                behavior = if (celebrate) AutonomousBehavior.CELEBRATING else AutonomousBehavior.PLAYING,
                action = if (celebrate) {
                    parseAction(a.celebrate, PetAction.READY)
                } else {
                    parseAction(pack.specialAction.action, PetAction.JUMP)
                },
                bubble = if (celebrate) p.pick(p.celebrating, seed) else p.pick(pack.specialAction.lines, seed),
                durationTicks = 22,
            )
        }

        // 6. Curious -> pet-specific curious prompt
        if (emotions.curiosity >= 75 && seed % 3 == 0) {
            return BehaviorDecision(
                behavior = AutonomousBehavior.PLAYING,
                action = parseAction(a.play, PetAction.JUMP),
                bubble = p.pick(p.curious, seed),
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

    fun extendedStateFor(behavior: AutonomousBehavior): ExtendedAnimState = when (behavior) {
        AutonomousBehavior.NAPPING -> ExtendedAnimState.SLEEPING
        AutonomousBehavior.SNACKING -> ExtendedAnimState.COFFEE
        AutonomousBehavior.SULKING -> ExtendedAnimState.SAD
        AutonomousBehavior.SEEKING_ATTENTION -> ExtendedAnimState.BORED
        AutonomousBehavior.CELEBRATING -> ExtendedAnimState.DELIGHTED
        AutonomousBehavior.PLAYING -> ExtendedAnimState.GIGGLE
        AutonomousBehavior.ROAMING, AutonomousBehavior.IDLE -> ExtendedAnimState.IDLE
    }
}
