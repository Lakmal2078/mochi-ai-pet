package com.mochipet.overlay

import com.mochipet.model.AnimationMode
import com.mochipet.model.ExtendedAnimState
import com.mochipet.model.PetAction
import org.json.JSONObject

enum class ActivitySource {
    INTERACTION,
    AGENT,
    USER_ACTIVITY,
    DEVICE,
    SYSTEM,
    IDLE,
}

data class PetStateMachineConfig(
    val boredAfterMs: Long = 5 * 60_000L,
    val coffeeAfterMs: Long = 10 * 60_000L,
    val sleepingAfterMs: Long = 15 * 60_000L,
    val breakReminderEnabled: Boolean = false,
    val breakReminderMs: Long = 60 * 60_000L,
    val staleAgentMs: Long = 10 * 60_000L,
    val staleUserActivityMs: Long = 5 * 60_000L,
    val defaultDebounceMs: Long = 350L,
    val animationMode: AnimationMode = AnimationMode.FULL,
    val smartActivityEnabled: Boolean = false,
    val aiAgentReactionsEnabled: Boolean = true,
)

data class PetActivityEvent(
    val state: ExtendedAnimState,
    val source: ActivitySource = ActivitySource.SYSTEM,
    val persistent: Boolean = false,
    val priority: Int? = null,
    val durationMs: Long? = null,
    val label: String = "",
    val cooldownKey: String? = null,
    val cooldownMs: Long = 0L,
    val timestampMs: Long? = null,
) {
    fun resolvedPriority(): Int = priority ?: PetStateMachine.defaultPriorityFor(source, state)
}

data class PetStateSnapshot(
    val state: ExtendedAnimState,
    val v3Action: PetAction,
    val source: ActivitySource,
    val priority: Int,
    val label: String,
    val isTemporary: Boolean,
    val isOneShot: Boolean,
    val shouldAnimate: Boolean,
    val reducedMotion: Boolean,
    val sinceMs: Long,
)

private data class ActiveStateSlot(
    val state: ExtendedAnimState,
    val source: ActivitySource,
    val priority: Int,
    val label: String,
    val startedAtMs: Long,
    val expiresAtMs: Long?,
)

/**
 * Deterministic, monotonic-clock pet state machine conceptually mirrored with Linux desktop.
 * Keeps device & AI agent activity strictly local; distinguishes passive user_activity from verified agent events.
 */
class PetStateMachine(
    initialConfig: PetStateMachineConfig = PetStateMachineConfig(),
    initialNowMs: Long = 0L,
) {
    var config: PetStateMachineConfig = initialConfig
        private set

    private var lastActivityMs: Long = initialNowMs
    private var continuousWorkSinceMs: Long? = null
    private var lastBreakReminderMs: Long = initialNowMs
    private var tempSlot: ActiveStateSlot? = null
    private var agentSlot: ActiveStateSlot? = null
    private var userSlot: ActiveStateSlot? = null
    private var deviceSlot: ActiveStateSlot? = null
    private val cooldowns = mutableMapOf<String, Long>()
    private val lastDebounce = mutableMapOf<Pair<ActivitySource, ExtendedAnimState>, Long>()
    private val tapTimestamps = ArrayDeque<Long>()
    private var currentState: ExtendedAnimState = ExtendedAnimState.IDLE
    private var currentSinceMs: Long = initialNowMs

    fun updateConfig(next: PetStateMachineConfig) {
        config = next
        if (!next.smartActivityEnabled) userSlot = null
        if (!next.aiAgentReactionsEnabled) agentSlot = null
    }

    fun clearLocalActivity(nowMs: Long) {
        userSlot = null
        agentSlot = null
        deviceSlot = null
        tempSlot = null
        cooldowns.clear()
        lastDebounce.clear()
        continuousWorkSinceMs = null
        lastActivityMs = nowMs
    }

    fun recordUserInteraction(kind: String = "pet", nowMs: Long): PetStateSnapshot {
        lastActivityMs = nowMs
        if (kind == "hurt") {
            pushEvent(
                PetActivityEvent(
                    state = ExtendedAnimState.HURT,
                    source = ActivitySource.INTERACTION,
                    persistent = false,
                    durationMs = 2200L,
                    label = "Hurt",
                    timestampMs = nowMs,
                ),
                nowMs = nowMs,
            )
            return evaluate(nowMs)
        }

        while (tapTimestamps.isNotEmpty() && nowMs - tapTimestamps.first() > 4000L) {
            tapTimestamps.removeFirst()
        }
        tapTimestamps.addLast(nowMs)
        val (state, dur) = when {
            tapTimestamps.size >= 5 -> {
                tapTimestamps.clear()
                Pair(ExtendedAnimState.DELIGHTED, 2200L)
            }
            tapTimestamps.size >= 2 -> Pair(ExtendedAnimState.GIGGLE, 1600L)
            else -> Pair(ExtendedAnimState.PETTED, 1400L)
        }
        pushEvent(
            PetActivityEvent(
                state = state,
                source = ActivitySource.INTERACTION,
                persistent = false,
                durationMs = dur,
                label = state.label,
                timestampMs = nowMs,
            ),
            nowMs = nowMs,
        )
        return evaluate(nowMs)
    }

    fun notifyUserReturned(hourOfDay: Int, nowMs: Long): PetStateSnapshot {
        lastActivityMs = nowMs
        if (deviceSlot?.state == ExtendedAnimState.SLEEPING) {
            deviceSlot = null
        }
        val greet = greetingStateForHour(hourOfDay)
        pushEvent(
            PetActivityEvent(
                state = greet,
                source = ActivitySource.DEVICE,
                persistent = false,
                priority = PRIORITY_GREETING_BREAK,
                durationMs = 3200L,
                label = greet.label,
                cooldownKey = "return_greeting",
                cooldownMs = 30_000L,
                timestampMs = nowMs,
            ),
            nowMs = nowMs,
        )
        return evaluate(nowMs)
    }

    fun pushEvent(event: PetActivityEvent, nowMs: Long): Boolean {
        val state = event.state
        if (event.source == ActivitySource.USER_ACTIVITY && !config.smartActivityEnabled) return false
        if (event.source == ActivitySource.AGENT && !config.aiAgentReactionsEnabled) return false
        // Passive user activity must never fabricate verified agent states
        if (event.source == ActivitySource.USER_ACTIVITY && state.isVerifiedAgentOnly) return false

        if (event.cooldownKey != null && event.cooldownMs > 0L) {
            val prev = cooldowns[event.cooldownKey]
            if (prev != null && nowMs - prev < event.cooldownMs) return false
            cooldowns[event.cooldownKey] = nowMs
        }

        if (event.source != ActivitySource.INTERACTION && config.defaultDebounceMs > 0L) {
            val key = Pair(event.source, state)
            val prev = lastDebounce[key]
            if (prev != null && nowMs - prev < config.defaultDebounceMs) return false
            lastDebounce[key] = nowMs
        }

        val priority = event.resolvedPriority()
        val isRestState = state in setOf(
            ExtendedAnimState.IDLE,
            ExtendedAnimState.BORED,
            ExtendedAnimState.COFFEE,
            ExtendedAnimState.SLEEPING,
            ExtendedAnimState.DISCONNECTED,
        )
        if (!isRestState && event.source in setOf(ActivitySource.INTERACTION, ActivitySource.AGENT, ActivitySource.USER_ACTIVITY)) {
            lastActivityMs = nowMs
            if (continuousWorkSinceMs == null) continuousWorkSinceMs = nowMs
        } else if (event.source == ActivitySource.AGENT && state == ExtendedAnimState.DISCONNECTED) {
            agentSlot = ActiveStateSlot(
                state = ExtendedAnimState.DISCONNECTED,
                source = ActivitySource.AGENT,
                priority = PRIORITY_DISCONNECTED,
                label = event.label.ifBlank { "Disconnected" },
                startedAtMs = nowMs,
                expiresAtMs = nowMs + 30_000L,
            )
            return true
        }

        if (event.persistent) {
            val expires = event.durationMs?.let { nowMs + it } ?: when (event.source) {
                ActivitySource.AGENT -> nowMs + config.staleAgentMs
                ActivitySource.USER_ACTIVITY -> nowMs + config.staleUserActivityMs
                else -> null
            }
            val slot = ActiveStateSlot(
                state = state,
                source = event.source,
                priority = priority,
                label = event.label.ifBlank { state.label },
                startedAtMs = nowMs,
                expiresAtMs = expires,
            )
            when (event.source) {
                ActivitySource.AGENT -> agentSlot = slot
                ActivitySource.DEVICE -> deviceSlot = slot
                else -> userSlot = slot
            }
            val curTemp = tempSlot
            if (curTemp != null && priority > curTemp.priority) {
                tempSlot = null
            }
            return true
        }

        val dur = event.durationMs ?: when (state) {
            ExtendedAnimState.SUCCESS -> 4_000L
            ExtendedAnimState.ERROR -> 6_000L
            ExtendedAnimState.FINISHED -> 5_000L
            else -> 2_400L
        }
        // A verified agent completion/result concludes the active tool/turn slot and settles into waiting afterward
        if (event.source == ActivitySource.AGENT && state in setOf(
                ExtendedAnimState.SUCCESS,
                ExtendedAnimState.FINISHED,
                ExtendedAnimState.ERROR,
            )
        ) {
            agentSlot = ActiveStateSlot(
                state = ExtendedAnimState.WAITING,
                source = ActivitySource.AGENT,
                priority = PRIORITY_AGENT_WAIT,
                label = "Waiting",
                startedAtMs = nowMs,
                expiresAtMs = nowMs + 2 * 60_000L,
            )
        }
        val curTemp = tempSlot
        if (curTemp != null && curTemp.expiresAtMs != null && nowMs < curTemp.expiresAtMs && priority < curTemp.priority) {
            return false
        }
        tempSlot = ActiveStateSlot(
            state = state,
            source = event.source,
            priority = priority,
            label = event.label.ifBlank { state.label },
            startedAtMs = nowMs,
            expiresAtMs = nowMs + dur.coerceAtLeast(200L),
        )
        return true
    }

    fun clearUserActivity() {
        userSlot = null
    }

    fun evaluate(nowMs: Long, externalIdleMs: Long? = null): PetStateSnapshot {
        if (tempSlot?.expiresAtMs?.let { nowMs >= it } == true) tempSlot = null
        if (agentSlot?.expiresAtMs?.let { nowMs >= it } == true) agentSlot = null
        if (userSlot?.expiresAtMs?.let { nowMs >= it } == true) userSlot = null
        if (deviceSlot?.expiresAtMs?.let { nowMs >= it } == true) deviceSlot = null

        val effectiveIdleMs = (externalIdleMs ?: (nowMs - lastActivityMs)).coerceAtLeast(0L)
        if (effectiveIdleMs >= config.coffeeAfterMs) {
            continuousWorkSinceMs = null
        }

        val workStart = continuousWorkSinceMs
        if (config.breakReminderEnabled &&
            workStart != null &&
            nowMs - workStart >= config.breakReminderMs &&
            nowMs - lastBreakReminderMs >= config.breakReminderMs
        ) {
            lastBreakReminderMs = nowMs
            continuousWorkSinceMs = nowMs
            pushEvent(
                PetActivityEvent(
                    state = ExtendedAnimState.STRETCH,
                    source = ActivitySource.SYSTEM,
                    persistent = false,
                    priority = PRIORITY_GREETING_BREAK,
                    durationMs = 4500L,
                    label = "Time to stretch!",
                    cooldownKey = "break_reminder",
                    cooldownMs = 60_000L,
                    timestampMs = nowMs,
                ),
                nowMs = nowMs,
            )
        }

        val candidates = mutableListOf<Pair<ActiveStateSlot, Boolean>>()
        tempSlot?.let { candidates.add(it to true) }
        agentSlot?.let { candidates.add(it to false) }
        deviceSlot?.let { candidates.add(it to false) }
        userSlot?.let {
            if (effectiveIdleMs < config.boredAfterMs) {
                candidates.add(it to false)
            }
        }

        val chosenState: ExtendedAnimState
        val chosenSource: ActivitySource
        val chosenPriority: Int
        val chosenLabel: String
        val isTemp: Boolean

        if (candidates.isNotEmpty()) {
            val winner = candidates.sortedWith(
                compareByDescending<Pair<ActiveStateSlot, Boolean>> { it.first.priority }
                    .thenByDescending { it.first.startedAtMs },
            ).first()
            chosenState = winner.first.state
            chosenSource = winner.first.source
            chosenPriority = winner.first.priority
            chosenLabel = winner.first.label
            isTemp = winner.second
        } else {
            isTemp = false
            chosenSource = ActivitySource.IDLE
            chosenPriority = PRIORITY_IDLE
            when {
                effectiveIdleMs >= config.sleepingAfterMs -> {
                    chosenState = ExtendedAnimState.SLEEPING
                    chosenLabel = "Napping"
                }
                effectiveIdleMs >= config.coffeeAfterMs -> {
                    chosenState = ExtendedAnimState.COFFEE
                    chosenLabel = "Coffee break"
                }
                effectiveIdleMs >= config.boredAfterMs -> {
                    chosenState = ExtendedAnimState.BORED
                    chosenLabel = "Bored"
                }
                else -> {
                    chosenState = ExtendedAnimState.IDLE
                    chosenLabel = "Idle"
                }
            }
        }

        if (chosenState != currentState) {
            currentState = chosenState
            currentSinceMs = nowMs
        }

        val reduced = config.animationMode != AnimationMode.FULL
        return PetStateSnapshot(
            state = chosenState,
            v3Action = chosenState.v3Fallback,
            source = chosenSource,
            priority = chosenPriority,
            label = chosenLabel,
            isTemporary = isTemp,
            isOneShot = chosenState.isOneShot,
            shouldAnimate = config.animationMode == AnimationMode.FULL,
            reducedMotion = reduced,
            sinceMs = currentSinceMs,
        )
    }

    companion object {
        const val PRIORITY_INTERACTION = 90
        const val PRIORITY_CRITICAL = 80
        const val PRIORITY_AGENT_ACTIVE = 65
        const val PRIORITY_AGENT_RESULT = 55
        const val PRIORITY_GREETING_BREAK = 45
        const val PRIORITY_USER_ACTIVITY = 35
        const val PRIORITY_AGENT_WAIT = 25
        const val PRIORITY_IDLE = 10
        const val PRIORITY_DISCONNECTED = 0

        fun greetingStateForHour(hourOfDay: Int): ExtendedAnimState = when (hourOfDay) {
            in 5..11 -> ExtendedAnimState.MORNING
            in 12..16 -> ExtendedAnimState.AFTERNOON
            in 17..21 -> ExtendedAnimState.EVENING
            else -> ExtendedAnimState.NIGHT
        }

        fun defaultPriorityFor(source: ActivitySource, state: ExtendedAnimState): Int {
            if (source == ActivitySource.INTERACTION || state in setOf(
                    ExtendedAnimState.PETTED,
                    ExtendedAnimState.GIGGLE,
                    ExtendedAnimState.DELIGHTED,
                    ExtendedAnimState.HURT,
                )
            ) {
                return PRIORITY_INTERACTION
            }
            if (state == ExtendedAnimState.PERMISSION || state == ExtendedAnimState.ERROR) {
                return PRIORITY_CRITICAL
            }
            if (source == ActivitySource.AGENT) {
                return when (state) {
                    ExtendedAnimState.TESTING,
                    ExtendedAnimState.CODING,
                    ExtendedAnimState.GIT,
                    ExtendedAnimState.MCP,
                    ExtendedAnimState.INVESTIGATING,
                    ExtendedAnimState.READING,
                    ExtendedAnimState.SEARCHING,
                    ExtendedAnimState.RUNNING,
                    ExtendedAnimState.WEB,
                    ExtendedAnimState.DELEGATING,
                    ExtendedAnimState.PLANNING,
                    ExtendedAnimState.THINKING -> PRIORITY_AGENT_ACTIVE
                    ExtendedAnimState.SUCCESS,
                    ExtendedAnimState.FINISHED -> PRIORITY_AGENT_RESULT
                    ExtendedAnimState.WAITING,
                    ExtendedAnimState.TIRED,
                    ExtendedAnimState.SAD -> PRIORITY_AGENT_WAIT
                    ExtendedAnimState.DISCONNECTED -> PRIORITY_DISCONNECTED
                    else -> PRIORITY_IDLE
                }
            }
            if (state in setOf(
                    ExtendedAnimState.MORNING,
                    ExtendedAnimState.AFTERNOON,
                    ExtendedAnimState.EVENING,
                    ExtendedAnimState.NIGHT,
                    ExtendedAnimState.STRETCH,
                )
            ) {
                return PRIORITY_GREETING_BREAK
            }
            if (source == ActivitySource.USER_ACTIVITY || source == ActivitySource.DEVICE) {
                return PRIORITY_USER_ACTIVITY
            }
            return PRIORITY_IDLE
        }
    }
}

/**
 * Normalized AI coding agent event for Android local bridges (Termux/Antigravity/Claude/Codex).
 * Never retains raw prompts, paths, or commands.
 */
data class NormalizedAgentEvent(
    val agent: String,
    val sessionId: String,
    val eventType: String,
    val activity: String? = null,
    val outcome: String? = null,
    val testVerdict: String? = null,
    val commit: Boolean = false,
    val reason: String? = null,
) {
    companion object {
        fun parseJson(raw: String): NormalizedAgentEvent? = runCatching {
            val j = JSONObject(raw)
            val agent = j.optString("agent").trim().lowercase()
            val eventType = j.optString("event_type").ifBlank { j.optString("eventType") }.trim().lowercase()
            if (agent !in setOf("antigravity", "claude", "codex") || eventType.isBlank()) return null
            NormalizedAgentEvent(
                agent = agent,
                sessionId = j.optString("session_id").ifBlank { j.optString("sessionId", "default") }.take(24),
                eventType = eventType,
                activity = j.optString("activity").trim().lowercase().ifBlank { null },
                outcome = j.optString("outcome").trim().lowercase().ifBlank { null },
                testVerdict = j.optString("test_verdict").ifBlank { j.optString("testVerdict") }.trim().lowercase().ifBlank { null },
                commit = j.optBoolean("commit", false),
                reason = j.optString("reason").trim().lowercase().ifBlank { null },
            )
        }.getOrNull()
    }
}

class AgentEventBridgeReducer {
    private val lastErrorAt = mutableMapOf<String, Long>()
    private val subagents = mutableMapOf<String, Int>()

    fun toActivityEvent(ev: NormalizedAgentEvent, nowMs: Long): PetActivityEvent? {
        val key = "${ev.agent}:${ev.sessionId}"
        return when (ev.eventType) {
            "session_start" -> PetActivityEvent(ExtendedAnimState.WAITING, ActivitySource.AGENT, persistent = true, label = "${ev.agent} connected", timestampMs = nowMs)
            "session_end" -> {
                subagents.remove(key)
                PetActivityEvent(ExtendedAnimState.DISCONNECTED, ActivitySource.AGENT, persistent = true, durationMs = 30_000L, label = "Agent disconnected", timestampMs = nowMs)
            }
            "prompt", "thinking" -> {
                val st = if ((subagents[key] ?: 0) > 0) ExtendedAnimState.DELEGATING else ExtendedAnimState.THINKING
                PetActivityEvent(st, ActivitySource.AGENT, persistent = true, label = st.label, timestampMs = nowMs)
            }
            "permission_request" -> PetActivityEvent(ExtendedAnimState.PERMISSION, ActivitySource.AGENT, persistent = true, label = "Needs approval", timestampMs = nowMs)
            "permission_denied" -> PetActivityEvent(ExtendedAnimState.WAITING, ActivitySource.AGENT, persistent = true, label = "Waiting", timestampMs = nowMs)
            "model_failed" -> {
                lastErrorAt[key] = nowMs
                PetActivityEvent(ExtendedAnimState.ERROR, ActivitySource.AGENT, persistent = false, durationMs = 6_000L, label = "Model error", timestampMs = nowMs)
            }
            "subagent_start" -> {
                subagents[key] = (subagents[key] ?: 0) + 1
                PetActivityEvent(ExtendedAnimState.DELEGATING, ActivitySource.AGENT, persistent = true, label = "Subagents", timestampMs = nowMs)
            }
            "subagent_stop" -> {
                val next = ((subagents[key] ?: 0) - 1).coerceAtLeast(0)
                subagents[key] = next
                val st = if (next > 0) ExtendedAnimState.DELEGATING else ExtendedAnimState.THINKING
                PetActivityEvent(st, ActivitySource.AGENT, persistent = true, label = st.label, timestampMs = nowMs)
            }
            "tool_start" -> {
                var st = when (ev.activity) {
                    "read" -> ExtendedAnimState.READING
                    "search" -> ExtendedAnimState.SEARCHING
                    "edit" -> ExtendedAnimState.CODING
                    "git" -> ExtendedAnimState.GIT
                    "test" -> ExtendedAnimState.TESTING
                    "web" -> ExtendedAnimState.WEB
                    "delegate" -> ExtendedAnimState.DELEGATING
                    "plan" -> ExtendedAnimState.PLANNING
                    "mcp" -> ExtendedAnimState.MCP
                    "ask" -> ExtendedAnimState.PERMISSION
                    else -> ExtendedAnimState.RUNNING
                }
                val prevErr = lastErrorAt[key]
                if ((st == ExtendedAnimState.READING || st == ExtendedAnimState.SEARCHING) && prevErr != null && nowMs - prevErr < 25_000L) {
                    st = ExtendedAnimState.INVESTIGATING
                }
                PetActivityEvent(st, ActivitySource.AGENT, persistent = true, label = st.label, timestampMs = nowMs)
            }
            "tool_end" -> when {
                ev.outcome == "failure" || ev.testVerdict == "fail" -> {
                    lastErrorAt[key] = nowMs
                    PetActivityEvent(ExtendedAnimState.ERROR, ActivitySource.AGENT, persistent = false, durationMs = 6_000L, label = "Failed", timestampMs = nowMs)
                }
                ev.testVerdict == "pass" -> PetActivityEvent(ExtendedAnimState.SUCCESS, ActivitySource.AGENT, persistent = false, durationMs = 4_000L, label = "Tests passed", timestampMs = nowMs)
                ev.commit && ev.outcome == "success" -> PetActivityEvent(ExtendedAnimState.SUCCESS, ActivitySource.AGENT, persistent = false, durationMs = 4_000L, label = "Committed", timestampMs = nowMs)
                else -> PetActivityEvent(ExtendedAnimState.THINKING, ActivitySource.AGENT, persistent = true, label = "Thinking", timestampMs = nowMs)
            }
            "turn_end" -> if (ev.reason == "error") {
                lastErrorAt[key] = nowMs
                PetActivityEvent(ExtendedAnimState.ERROR, ActivitySource.AGENT, persistent = false, durationMs = 6_000L, label = "Turn failed", timestampMs = nowMs)
            } else {
                PetActivityEvent(ExtendedAnimState.FINISHED, ActivitySource.AGENT, persistent = false, durationMs = 5_000L, label = "Finished", timestampMs = nowMs)
            }
            else -> null
        }
    }
}
