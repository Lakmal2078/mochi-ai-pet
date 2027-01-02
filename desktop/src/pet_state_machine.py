from __future__ import annotations

"""Deterministic, monotonic-clock Pet State Machine shared conceptually between Linux and Android.

Supports all 33 CodePuff animation states, event priorities, persistent activities,
temporary reactions with restoration to previous activity, cooldowns/debouncing,
idle progression, break reminders, stale-event expiration, and motion modes.
"""

from dataclasses import dataclass, field
import time
from typing import Dict, Optional, Set, Tuple

ALL_33_STATES: Tuple[str, ...] = (
    # Idle and rest
    "idle",
    "bored",
    "coffee",
    "sleeping",
    # AI and development activities
    "thinking",
    "reading",
    "searching",
    "investigating",
    "coding",
    "running",
    "git",
    "mcp",
    "testing",
    "web",
    "delegating",
    "planning",
    # Result and connection states
    "success",
    "error",
    "permission",
    "waiting",
    "finished",
    "tired",
    "sad",
    "disconnected",
    # Interaction and time-based reactions
    "petted",
    "giggle",
    "delighted",
    "morning",
    "afternoon",
    "evening",
    "night",
    "stretch",
    "hurt",
)

ALL_33_STATES_SET: Set[str] = set(ALL_33_STATES)

ONE_SHOT_STATES: Set[str] = {
    "petted",
    "giggle",
    "delighted",
    "hurt",
    "morning",
    "afternoon",
    "evening",
    "night",
    "stretch",
}

# Verified agent-only states that passive OS app categorization must NEVER fabricate.
VERIFIED_AGENT_ONLY_STATES: Set[str] = {
    "testing",
    "success",
    "error",
    "permission",
    "git",
    "mcp",
    "delegating",
    "planning",
    "investigating",
    "finished",
}

# Fallback mapping from any of the 33 extended states to classic Antigravity Pet v3 actions.
EXTENDED_TO_V3_ACTION: Dict[str, str] = {
    "idle": "idle",
    "bored": "idle",
    "coffee": "idle",
    "sleeping": "idle",
    "thinking": "needs_input",
    "reading": "running",
    "searching": "running",
    "investigating": "needs_input",
    "coding": "running",
    "running": "running",
    "git": "running",
    "mcp": "running",
    "testing": "running",
    "web": "running",
    "delegating": "running",
    "planning": "needs_input",
    "success": "ready",
    "error": "blocked",
    "permission": "needs_input",
    "waiting": "needs_input",
    "finished": "ready",
    "tired": "blocked",
    "sad": "blocked",
    "disconnected": "idle",
    "petted": "ready",
    "giggle": "jump",
    "delighted": "jump",
    "morning": "wave",
    "afternoon": "wave",
    "evening": "wave",
    "night": "idle",
    "stretch": "jump",
    "hurt": "blocked",
}

PRIORITY_INTERACTION = 90
PRIORITY_CRITICAL = 80
PRIORITY_AGENT_ACTIVE = 65
PRIORITY_AGENT_RESULT = 55
PRIORITY_GREETING_BREAK = 45
PRIORITY_USER_ACTIVITY = 35
PRIORITY_AGENT_WAIT = 25
PRIORITY_IDLE = 10
PRIORITY_DISCONNECTED = 0


def default_priority_for(source: str, state: str) -> int:
    if source == "interaction" or state in ("petted", "giggle", "delighted", "hurt"):
        return PRIORITY_INTERACTION
    if state in ("permission", "error"):
        return PRIORITY_CRITICAL
    if source == "agent":
        if state in (
            "testing", "coding", "git", "mcp", "investigating", "reading",
            "searching", "running", "web", "delegating", "planning", "thinking",
        ):
            return PRIORITY_AGENT_ACTIVE
        if state in ("success", "finished"):
            return PRIORITY_AGENT_RESULT
        if state in ("waiting", "tired", "sad"):
            return PRIORITY_AGENT_WAIT
        if state == "disconnected":
            return PRIORITY_DISCONNECTED
        return PRIORITY_IDLE
    if state in ("morning", "afternoon", "evening", "night", "stretch"):
        return PRIORITY_GREETING_BREAK
    if source in ("user_activity", "device"):
        if state in ("tired", "disconnected", "sleeping"):
            return PRIORITY_USER_ACTIVITY
        if state == "success":
            return PRIORITY_GREETING_BREAK
        return PRIORITY_USER_ACTIVITY
    return PRIORITY_IDLE


def greeting_state_for_hour(hour_of_day: int) -> str:
    if 5 <= hour_of_day <= 11:
        return "morning"
    if 12 <= hour_of_day <= 16:
        return "afternoon"
    if 17 <= hour_of_day <= 21:
        return "evening"
    return "night"


@dataclass(frozen=True)
class StateMachineConfig:
    bored_after_ms: int = 5 * 60_000
    coffee_after_ms: int = 10 * 60_000
    sleeping_after_ms: int = 15 * 60_000
    break_reminder_enabled: bool = False
    break_reminder_ms: int = 60 * 60_000
    stale_agent_ms: int = 10 * 60_000
    stale_user_activity_ms: int = 5 * 60_000
    default_debounce_ms: int = 350
    animation_mode: str = "full"  # full | reduced | disabled
    smart_activity_enabled: bool = False
    ai_agent_reactions_enabled: bool = True


@dataclass(frozen=True)
class ActivityEvent:
    state: str
    source: str = "system"  # interaction | agent | user_activity | device | system
    persistent: bool = False
    priority: Optional[int] = None
    duration_ms: Optional[int] = None
    label: str = ""
    cooldown_key: Optional[str] = None
    cooldown_ms: int = 0
    timestamp_ms: Optional[int] = None

    def resolved_priority(self) -> int:
        if self.priority is not None:
            return self.priority
        return default_priority_for(self.source, self.state)


@dataclass
class _ActiveSlot:
    state: str
    source: str
    priority: int
    label: str
    started_at_ms: int
    expires_at_ms: Optional[int]


@dataclass(frozen=True)
class StateSnapshot:
    state: str
    v3_action: str
    source: str
    priority: int
    label: str
    is_temporary: bool
    is_one_shot: bool
    should_animate: bool
    reduced_motion: bool
    since_ms: int


class PetStateMachine:
    """Deterministic state machine with monotonic timestamps.

    All time-dependent methods accept an explicit `now_ms` for deterministic testing.
    """

    def __init__(
        self,
        config: Optional[StateMachineConfig] = None,
        now_ms: Optional[int] = None,
    ) -> None:
        self.config = config or StateMachineConfig()
        t0 = self._now(now_ms)
        self._last_activity_ms: int = t0
        self._continuous_work_since_ms: Optional[int] = None
        self._last_break_reminder_ms: int = t0
        self._temp: Optional[_ActiveSlot] = None
        self._agent_slot: Optional[_ActiveSlot] = None
        self._user_slot: Optional[_ActiveSlot] = None
        self._device_slot: Optional[_ActiveSlot] = None
        self._cooldowns: Dict[str, int] = {}
        self._last_debounce: Dict[Tuple[str, str], int] = {}
        self._tap_times_ms: list[int] = []
        self._was_deep_idle: bool = False
        self._current_state: str = "idle"
        self._current_since_ms: int = t0

    @staticmethod
    def _now(now_ms: Optional[int]) -> int:
        return int(time.monotonic() * 1000) if now_ms is None else int(now_ms)

    def update_config(self, config: StateMachineConfig) -> None:
        self.config = config
        if not config.smart_activity_enabled:
            self._user_slot = None
        if not config.ai_agent_reactions_enabled:
            self._agent_slot = None

    def clear_local_activity(self, now_ms: Optional[int] = None) -> None:
        """Privacy control: clear in-memory local activity & agent slots."""
        t = self._now(now_ms)
        self._user_slot = None
        self._agent_slot = None
        self._device_slot = None
        self._temp = None
        self._cooldowns.clear()
        self._last_debounce.clear()
        self._continuous_work_since_ms = None
        self._last_activity_ms = t

    def record_user_interaction(self, kind: str = "pet", now_ms: Optional[int] = None) -> StateSnapshot:
        """Handle direct user interactions (pet escalation, hurt, etc.)."""
        t = self._now(now_ms)
        self._last_activity_ms = t
        self._was_deep_idle = False

        if kind == "hurt":
            self.push_event(
                ActivityEvent(
                    state="hurt",
                    source="interaction",
                    persistent=False,
                    duration_ms=2200,
                    label="Hurt",
                    timestamp_ms=t,
                ),
                now_ms=t,
            )
            return self.evaluate(now_ms=t)

        # Escalate rapid petting: 1 -> petted, 2..4 -> giggle, 5+ -> delighted
        self._tap_times_ms = [ts for ts in self._tap_times_ms if t - ts <= 4000]
        self._tap_times_ms.append(t)
        count = len(self._tap_times_ms)
        if count >= 5:
            state, duration = "delighted", 2200
            self._tap_times_ms.clear()
        elif count >= 2:
            state, duration = "giggle", 1600
        else:
            state, duration = "petted", 1400

        self.push_event(
            ActivityEvent(
                state=state,
                source="interaction",
                persistent=False,
                duration_ms=duration,
                label=state.title(),
                timestamp_ms=t,
            ),
            now_ms=t,
        )
        return self.evaluate(now_ms=t)

    def notify_user_returned(self, hour_of_day: int, now_ms: Optional[int] = None) -> StateSnapshot:
        """Trigger a time-of-day greeting when returning from lock or extended idle."""
        t = self._now(now_ms)
        self._last_activity_ms = t
        self._was_deep_idle = False
        if self._device_slot and self._device_slot.state == "sleeping":
            self._device_slot = None
        greet = greeting_state_for_hour(hour_of_day)
        self.push_event(
            ActivityEvent(
                state=greet,
                source="device",
                persistent=False,
                priority=PRIORITY_GREETING_BREAK,
                duration_ms=3200,
                label=f"Good {greet}",
                cooldown_key="return_greeting",
                cooldown_ms=30_000,
                timestamp_ms=t,
            ),
            now_ms=t,
        )
        return self.evaluate(now_ms=t)

    def notify_screen_locked(self, locked: bool, hour_of_day: int = 12, now_ms: Optional[int] = None) -> StateSnapshot:
        t = self._now(now_ms)
        if locked:
            self._device_slot = _ActiveSlot(
                state="sleeping",
                source="device",
                priority=PRIORITY_USER_ACTIVITY + 2,
                label="Screen locked",
                started_at_ms=t,
                expires_at_ms=None,
            )
            self._continuous_work_since_ms = None
            return self.evaluate(now_ms=t)
        if self._device_slot and self._device_slot.state == "sleeping":
            self._device_slot = None
        return self.notify_user_returned(hour_of_day=hour_of_day, now_ms=t)

    def push_event(self, event: ActivityEvent, now_ms: Optional[int] = None) -> bool:
        """Ingest an activity event. Returns True if accepted, False if filtered/rejected."""
        t = self._now(now_ms if now_ms is not None else event.timestamp_ms)
        state = event.state.strip().lower()
        if state not in ALL_33_STATES_SET:
            return False

        # Respect opt-in toggles
        if event.source == "user_activity" and not self.config.smart_activity_enabled:
            return False
        if event.source == "agent" and not self.config.ai_agent_reactions_enabled:
            return False

        # Enforce strict honesty: passive user_activity cannot fabricate verified agent states
        if event.source == "user_activity" and state in VERIFIED_AGENT_ONLY_STATES:
            return False

        # Cooldown check
        if event.cooldown_key and event.cooldown_ms > 0:
            last_cd = self._cooldowns.get(event.cooldown_key)
            if last_cd is not None and (t - last_cd) < event.cooldown_ms:
                return False
            self._cooldowns[event.cooldown_key] = t

        # Debounce rapid duplicate non-interaction events
        if event.source != "interaction" and self.config.default_debounce_ms > 0:
            dkey = (event.source, state)
            last_d = self._last_debounce.get(dkey)
            if last_d is not None and (t - last_d) < self.config.default_debounce_ms:
                return False
            self._last_debounce[dkey] = t

        priority = event.resolved_priority()

        # Any active work or interaction resets idle clock
        if event.source in ("interaction", "agent", "user_activity") and state not in (
            "idle", "bored", "coffee", "sleeping", "disconnected",
        ):
            self._last_activity_ms = t
            if self._continuous_work_since_ms is None:
                self._continuous_work_since_ms = t
        elif state in ("idle", "sleeping", "disconnected"):
            if event.source == "agent":
                self._agent_slot = (
                    _ActiveSlot(
                        state=state,
                        source="agent",
                        priority=priority,
                        label=event.label,
                        started_at_ms=t,
                        expires_at_ms=t + 30_000 if state == "disconnected" else None,
                    )
                    if state == "disconnected"
                    else None
                )
                return True

        if event.persistent:
            expires = (
                t + event.duration_ms
                if event.duration_ms is not None
                else (
                    t + self.config.stale_agent_ms
                    if event.source == "agent"
                    else (t + self.config.stale_user_activity_ms if event.source == "user_activity" else None)
                )
            )
            slot = _ActiveSlot(
                state=state,
                source=event.source,
                priority=priority,
                label=event.label,
                started_at_ms=t,
                expires_at_ms=expires,
            )
            if event.source == "agent":
                self._agent_slot = slot
            elif event.source == "user_activity":
                self._user_slot = slot
            elif event.source == "device":
                self._device_slot = slot
            else:
                self._user_slot = slot
            # Higher-priority persistent event interrupts lower-priority temp reaction
            if self._temp is not None and priority > self._temp.priority:
                self._temp = None
            return True

        # Temporary reaction
        dur = event.duration_ms
        if dur is None:
            dur = 4000 if state == "success" else 6000 if state == "error" else 5000 if state == "finished" else 2400

        # A verified agent completion/result concludes the active tool/turn slot and settles into waiting after the temp banner
        if event.source == "agent" and state in ("success", "finished", "error"):
            self._agent_slot = _ActiveSlot(
                state="waiting",
                source="agent",
                priority=PRIORITY_AGENT_WAIT,
                label="Waiting",
                started_at_ms=t,
                expires_at_ms=t + 2 * 60_000,
            )

        # Allow equal or higher priority to interrupt active temporary reaction
        if self._temp is not None and self._temp.expires_at_ms is not None and t < self._temp.expires_at_ms:
            if priority < self._temp.priority:
                return False

        self._temp = _ActiveSlot(
            state=state,
            source=event.source,
            priority=priority,
            label=event.label,
            started_at_ms=t,
            expires_at_ms=t + max(200, dur),
        )
        return True

    def clear_agent_state(self, disconnected: bool = False, now_ms: Optional[int] = None) -> None:
        t = self._now(now_ms)
        if disconnected:
            self._agent_slot = _ActiveSlot(
                state="disconnected",
                source="agent",
                priority=PRIORITY_DISCONNECTED,
                label="Agent disconnected",
                started_at_ms=t,
                expires_at_ms=t + 30_000,
            )
        else:
            self._agent_slot = None

    def clear_user_activity(self) -> None:
        self._user_slot = None

    def evaluate(
        self,
        now_ms: Optional[int] = None,
        os_idle_ms: Optional[int] = None,
        hour_of_day: Optional[int] = None,
    ) -> StateSnapshot:
        """Compute the active animation state deterministically at `now_ms`."""
        t = self._now(now_ms)

        # Expire stale slots
        if self._temp is not None and self._temp.expires_at_ms is not None and t >= self._temp.expires_at_ms:
            self._temp = None
        if self._agent_slot is not None and self._agent_slot.expires_at_ms is not None and t >= self._agent_slot.expires_at_ms:
            self._agent_slot = None
        if self._user_slot is not None and self._user_slot.expires_at_ms is not None and t >= self._user_slot.expires_at_ms:
            self._user_slot = None
        if self._device_slot is not None and self._device_slot.expires_at_ms is not None and t >= self._device_slot.expires_at_ms:
            self._device_slot = None

        # Detect return from extended OS idle
        effective_idle_ms = os_idle_ms if os_idle_ms is not None else max(0, t - self._last_activity_ms)
        if effective_idle_ms >= self.config.coffee_after_ms:
            self._was_deep_idle = True
            self._continuous_work_since_ms = None
        elif self._was_deep_idle and os_idle_ms is not None and os_idle_ms < 5_000:
            self._was_deep_idle = False
            hr = hour_of_day if hour_of_day is not None else time.localtime().tm_hour
            self.notify_user_returned(hour_of_day=hr, now_ms=t)

        # Break reminder check when continuously active
        if (
            self.config.break_reminder_enabled
            and self._continuous_work_since_ms is not None
            and (t - self._continuous_work_since_ms) >= self.config.break_reminder_ms
            and (t - self._last_break_reminder_ms) >= self.config.break_reminder_ms
        ):
            self._last_break_reminder_ms = t
            self._continuous_work_since_ms = t
            self.push_event(
                ActivityEvent(
                    state="stretch",
                    source="system",
                    persistent=False,
                    priority=PRIORITY_GREETING_BREAK,
                    duration_ms=4500,
                    label="Time for a quick stretch!",
                    cooldown_key="break_reminder",
                    cooldown_ms=60_000,
                    timestamp_ms=t,
                ),
                now_ms=t,
            )

        # Gather competing candidate slots
        candidates: list[Tuple[int, int, _ActiveSlot, bool]] = []
        if self._temp is not None:
            candidates.append((self._temp.priority, self._temp.started_at_ms, self._temp, True))
        if self._agent_slot is not None:
            candidates.append((self._agent_slot.priority, self._agent_slot.started_at_ms, self._agent_slot, False))
        if self._device_slot is not None:
            candidates.append((self._device_slot.priority, self._device_slot.started_at_ms, self._device_slot, False))
        if self._user_slot is not None:
            # If user is genuinely OS-idle beyond bored threshold, let idle progression take over
            if effective_idle_ms < self.config.bored_after_ms:
                candidates.append((self._user_slot.priority, self._user_slot.started_at_ms, self._user_slot, False))

        if candidates:
            # Highest priority wins; ties break by most recently started
            candidates.sort(key=lambda item: (item[0], item[1]), reverse=True)
            _, _, winner, is_temp = candidates[0]
            chosen_state = winner.state
            chosen_source = winner.source
            chosen_priority = winner.priority
            chosen_label = winner.label
        else:
            is_temp = False
            chosen_source = "idle"
            chosen_priority = PRIORITY_IDLE
            if effective_idle_ms >= self.config.sleeping_after_ms:
                chosen_state = "sleeping"
                chosen_label = "Napping"
            elif effective_idle_ms >= self.config.coffee_after_ms:
                chosen_state = "coffee"
                chosen_label = "Coffee break"
            elif effective_idle_ms >= self.config.bored_after_ms:
                chosen_state = "bored"
                chosen_label = "Bored"
            else:
                chosen_state = "idle"
                chosen_label = "Idle"

        if chosen_state != self._current_state:
            self._current_state = chosen_state
            self._current_since_ms = t

        mode = self.config.animation_mode
        should_animate = mode == "full"
        reduced_motion = mode in ("reduced", "disabled")

        return StateSnapshot(
            state=chosen_state,
            v3_action=EXTENDED_TO_V3_ACTION.get(chosen_state, "idle"),
            source=chosen_source,
            priority=chosen_priority,
            label=chosen_label,
            is_temporary=is_temp,
            is_one_shot=chosen_state in ONE_SHOT_STATES,
            should_animate=should_animate,
            reduced_motion=reduced_motion,
            since_ms=self._current_since_ms,
        )
