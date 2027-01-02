package com.mochipet.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.mochipet.model.ActivityTrigger
import com.mochipet.model.ExtendedAnimState
import com.mochipet.model.PetAction
import com.mochipet.model.PetPackManifest
import kotlin.math.abs

data class ReactionOutcome(
    val action: PetAction,
    val mood: String,
    val bubble: String,
    val energyDelta: Int = 0,
    val affectionDelta: Int = 0,
    val durationTicks: Int = 18,
    val extendedState: ExtendedAnimState = ExtendedAnimState.IDLE,
)

enum class AppCategory {
    CODING,
    MEDIA,
    MESSAGING,
    GAMING,
    BROWSING,
    READING,
    OTHER,
}

/**
 * Pure Kotlin activity-to-animation mapper and package classifier (fully unit-testable).
 */
object ActivityMapper {

    private fun resolveAction(name: String, fallback: PetAction): PetAction {
        return runCatching { PetAction.valueOf(name.trim().uppercase()) }.getOrDefault(fallback)
    }

    fun reactionFor(
        trigger: ActivityTrigger,
        pack: PetPackManifest,
        seed: Int = 0,
        hourOfDay: Int = 12,
    ): ReactionOutcome {
        val p = pack.personality
        val a = pack.actions
        return when (trigger) {
            ActivityTrigger.TAP -> ReactionOutcome(
                action = if (seed % 2 == 0) resolveAction(a.tap, PetAction.WAVE) else PetAction.JUMP,
                mood = "happy",
                bubble = p.pick(p.tap, seed),
                affectionDelta = 1,
                durationTicks = 15,
            )

            ActivityTrigger.PETTING -> ReactionOutcome(
                action = resolveAction(a.pet, PetAction.READY),
                mood = "love",
                bubble = p.pick(p.pet, seed),
                affectionDelta = 2,
                durationTicks = 22,
            )

            ActivityTrigger.DRAG -> ReactionOutcome(
                action = PetAction.JUMP,
                mood = "playful",
                bubble = p.pick(p.drag, seed),
                durationTicks = 12,
            )

            ActivityTrigger.SHAKE_DIZZY -> ReactionOutcome(
                action = PetAction.BLOCKED,
                mood = "dizzy",
                bubble = p.pick(p.dizzy, seed),
                energyDelta = -2,
                durationTicks = 24,
            )

            ActivityTrigger.LONG_PRESS -> ReactionOutcome(
                action = PetAction.NEEDS_INPUT,
                mood = "curious",
                bubble = p.longPress.ifBlank { "${pack.shortName}: What should we do? ✨" },
                durationTicks = 24,
            )

            ActivityTrigger.CHARGING -> ReactionOutcome(
                action = PetAction.READY,
                mood = "excited",
                bubble = p.pick(p.charging, seed),
                energyDelta = 15,
                durationTicks = 22,
            )

            ActivityTrigger.UNPLUGGED -> ReactionOutcome(
                action = PetAction.WAVE,
                mood = "happy",
                bubble = p.pick(p.unplugged, seed),
                durationTicks = 18,
            )

            ActivityTrigger.LOW_BATTERY -> ReactionOutcome(
                action = PetAction.BLOCKED,
                mood = "dizzy",
                bubble = p.pick(p.lowBattery, seed),
                energyDelta = -10,
                durationTicks = 26,
            )

            ActivityTrigger.SCREEN_UNLOCK -> {
                val timeGreeting = when (hourOfDay) {
                    in 5..11 -> "${p.morning.trim()} "
                    in 12..16 -> "${p.afternoon.trim()} "
                    in 17..21 -> "${p.evening.trim()} "
                    else -> "${p.lateNight.trim()} "
                }
                ReactionOutcome(
                    action = resolveAction(a.tap, PetAction.WAVE),
                    mood = "happy",
                    bubble = timeGreeting + p.pick(p.unlock, seed),
                    durationTicks = 22,
                )
            }

            ActivityTrigger.MUSIC_PLAYING -> ReactionOutcome(
                action = if (seed % 2 == 0) PetAction.READY else PetAction.JUMP,
                mood = "excited",
                bubble = p.pick(p.music, seed),
                affectionDelta = 1,
                durationTicks = 22,
            )

            ActivityTrigger.NETWORK_OFFLINE -> ReactionOutcome(
                action = PetAction.BLOCKED,
                mood = "dizzy",
                bubble = p.pick(p.offline, seed),
                durationTicks = 20,
            )

            ActivityTrigger.NETWORK_ONLINE -> ReactionOutcome(
                action = PetAction.READY,
                mood = "happy",
                bubble = p.pick(p.online, seed),
                durationTicks = 18,
            )

            ActivityTrigger.APP_CODING -> ReactionOutcome(
                action = resolveAction(a.work, PetAction.RUNNING),
                mood = "working",
                bubble = p.pick(p.coding, seed),
                durationTicks = 26,
            )

            ActivityTrigger.APP_MEDIA -> ReactionOutcome(
                action = PetAction.READY,
                mood = "excited",
                bubble = p.pick(p.music, seed),
                durationTicks = 22,
            )

            ActivityTrigger.APP_MESSAGING -> ReactionOutcome(
                action = PetAction.NEEDS_INPUT,
                mood = "curious",
                bubble = p.pick(p.chatting, seed),
                durationTicks = 20,
            )

            ActivityTrigger.APP_GAMING -> ReactionOutcome(
                action = resolveAction(a.play, PetAction.JUMP),
                mood = "playful",
                bubble = p.pick(p.gaming, seed),
                durationTicks = 22,
                extendedState = ExtendedAnimState.RUNNING,
            )

            ActivityTrigger.APP_BROWSING -> ReactionOutcome(
                action = PetAction.RUNNING,
                mood = "curious",
                bubble = p.pick(p.curious, seed),
                durationTicks = 22,
                extendedState = ExtendedAnimState.WEB,
            )

            ActivityTrigger.APP_READING -> ReactionOutcome(
                action = PetAction.RUNNING,
                mood = "calm",
                bubble = p.pick(p.curious, seed),
                durationTicks = 22,
                extendedState = ExtendedAnimState.READING,
            )

            ActivityTrigger.FEED -> ReactionOutcome(
                action = resolveAction(a.feed, PetAction.READY),
                mood = "happy",
                bubble = p.pick(p.feed, seed),
                energyDelta = 20,
                affectionDelta = 3,
                durationTicks = 22,
            )

            ActivityTrigger.PLAY -> ReactionOutcome(
                action = resolveAction(a.play, PetAction.JUMP),
                mood = "playful",
                bubble = p.pick(p.pet, seed),
                energyDelta = -5,
                affectionDelta = 4,
                durationTicks = 22,
            )

            ActivityTrigger.WORK -> ReactionOutcome(
                action = resolveAction(a.work, PetAction.RUNNING),
                mood = "working",
                bubble = p.pick(p.coding, seed),
                energyDelta = -4,
                affectionDelta = 2,
                durationTicks = 24,
            )

            ActivityTrigger.CELEBRATE -> ReactionOutcome(
                action = resolveAction(a.celebrate, PetAction.READY),
                mood = "excited",
                bubble = p.pick(p.celebrating.ifEmpty { p.pet }, seed),
                affectionDelta = 2,
                durationTicks = 24,
            )

            ActivityTrigger.SLEEP -> ReactionOutcome(
                action = resolveAction(a.sleep, PetAction.IDLE),
                mood = "sleepy",
                bubble = p.pick(p.sleep, seed),
                energyDelta = 35,
                durationTicks = 26,
            )

            ActivityTrigger.SPECIAL -> {
                val sp = pack.specialAction
                ReactionOutcome(
                    action = resolveAction(sp.action, PetAction.READY),
                    mood = sp.mood,
                    bubble = p.pick(sp.lines, seed),
                    energyDelta = sp.energyDelta,
                    affectionDelta = sp.affectionDelta,
                    durationTicks = 26,
                )
            }
        }
    }

    fun classifyPackage(packageName: String, isGameCategory: Boolean = false): AppCategory {
        val pkg = packageName.lowercase()
        if (pkg.isBlank() || pkg == "com.mochipet" || pkg.contains("launcher") || pkg == "com.android.systemui") {
            return AppCategory.OTHER
        }
        if (isGameCategory || GAME_TOKENS.any { pkg.contains(it) }) {
            return AppCategory.GAMING
        }
        if (CODING_TOKENS.any { pkg.contains(it) }) {
            return AppCategory.CODING
        }
        if (MEDIA_TOKENS.any { pkg.contains(it) }) {
            return AppCategory.MEDIA
        }
        if (MESSAGING_TOKENS.any { pkg.contains(it) }) {
            return AppCategory.MESSAGING
        }
        if (READING_TOKENS.any { pkg.contains(it) }) {
            return AppCategory.READING
        }
        if (BROWSING_TOKENS.any { pkg.contains(it) }) {
            return AppCategory.BROWSING
        }
        return AppCategory.OTHER
    }

    fun triggerForAppCategory(category: AppCategory): ActivityTrigger? = when (category) {
        AppCategory.CODING -> ActivityTrigger.APP_CODING
        AppCategory.MEDIA -> ActivityTrigger.APP_MEDIA
        AppCategory.MESSAGING -> ActivityTrigger.APP_MESSAGING
        AppCategory.GAMING -> ActivityTrigger.APP_GAMING
        AppCategory.BROWSING -> ActivityTrigger.APP_BROWSING
        AppCategory.READING -> ActivityTrigger.APP_READING
        AppCategory.OTHER -> null
    }

    fun extendedStateForAppCategory(category: AppCategory): ExtendedAnimState? = when (category) {
        AppCategory.CODING -> ExtendedAnimState.CODING
        AppCategory.MEDIA -> ExtendedAnimState.COFFEE
        AppCategory.MESSAGING -> ExtendedAnimState.WAITING
        AppCategory.GAMING -> ExtendedAnimState.RUNNING
        AppCategory.BROWSING -> ExtendedAnimState.WEB
        AppCategory.READING -> ExtendedAnimState.READING
        AppCategory.OTHER -> null
    }

    fun isLocalOnlyActivityTrigger(trigger: ActivityTrigger): Boolean = when (trigger) {
        ActivityTrigger.APP_CODING,
        ActivityTrigger.APP_MEDIA,
        ActivityTrigger.APP_MESSAGING,
        ActivityTrigger.APP_GAMING,
        ActivityTrigger.APP_BROWSING,
        ActivityTrigger.APP_READING,
        ActivityTrigger.MUSIC_PLAYING,
        ActivityTrigger.SCREEN_UNLOCK,
        ActivityTrigger.CHARGING,
        ActivityTrigger.UNPLUGGED,
        ActivityTrigger.LOW_BATTERY,
        ActivityTrigger.NETWORK_OFFLINE,
        ActivityTrigger.NETWORK_ONLINE -> true
        else -> false
    }

    fun extendedStateForTrigger(trigger: ActivityTrigger, hourOfDay: Int = 12): ExtendedAnimState = when (trigger) {
        ActivityTrigger.TAP -> ExtendedAnimState.PETTED
        ActivityTrigger.PETTING -> ExtendedAnimState.DELIGHTED
        ActivityTrigger.DRAG -> ExtendedAnimState.GIGGLE
        ActivityTrigger.SHAKE_DIZZY -> ExtendedAnimState.HURT
        ActivityTrigger.LONG_PRESS -> ExtendedAnimState.WAITING
        ActivityTrigger.CHARGING -> ExtendedAnimState.DELIGHTED
        ActivityTrigger.UNPLUGGED -> ExtendedAnimState.IDLE
        ActivityTrigger.LOW_BATTERY -> ExtendedAnimState.TIRED
        ActivityTrigger.SCREEN_UNLOCK -> PetStateMachine.greetingStateForHour(hourOfDay)
        ActivityTrigger.MUSIC_PLAYING -> ExtendedAnimState.COFFEE
        ActivityTrigger.NETWORK_OFFLINE -> ExtendedAnimState.DISCONNECTED
        ActivityTrigger.NETWORK_ONLINE -> ExtendedAnimState.DELIGHTED
        ActivityTrigger.APP_CODING -> ExtendedAnimState.CODING
        ActivityTrigger.APP_MEDIA -> ExtendedAnimState.COFFEE
        ActivityTrigger.APP_MESSAGING -> ExtendedAnimState.WAITING
        ActivityTrigger.APP_GAMING -> ExtendedAnimState.RUNNING
        ActivityTrigger.APP_BROWSING -> ExtendedAnimState.WEB
        ActivityTrigger.APP_READING -> ExtendedAnimState.READING
        ActivityTrigger.FEED -> ExtendedAnimState.COFFEE
        ActivityTrigger.PLAY -> ExtendedAnimState.GIGGLE
        ActivityTrigger.WORK -> ExtendedAnimState.CODING
        ActivityTrigger.CELEBRATE -> ExtendedAnimState.DELIGHTED
        ActivityTrigger.SLEEP -> ExtendedAnimState.SLEEPING
        ActivityTrigger.SPECIAL -> ExtendedAnimState.DELIGHTED
    }

    private val CODING_TOKENS = listOf(
        "termux",
        "github",
        "gitlab",
        "aide",
        "acode",
        "spck",
        "replit",
        "vscode",
        "codeeditor",
        "pydroid",
        "juicessh",
        "connectbot",
        "termius",
        "qpython",
        "kotlin",
    )

    private val MEDIA_TOKENS = listOf(
        "youtube",
        "spotify",
        "netflix",
        "vlc",
        "music",
        "soundcloud",
        "deezer",
        "twitch",
        "tiktok",
        "musically",
        "mxtech",
        "podcast",
    )

    private val MESSAGING_TOKENS = listOf(
        "whatsapp",
        "telegram",
        "discord",
        "messenger",
        "orca",
        "viber",
        "signal",
        "slack",
        "teams",
        "messaging",
        "sms",
    )

    private val GAME_TOKENS = listOf(
        "supercell",
        "pubg",
        "freefire",
        "minecraft",
        "roblox",
        "genshin",
        "mobilelegends",
        "chess",
        "candycrush",
        "unity",
        ".game",
        "games",
    )

    private val BROWSING_TOKENS = listOf(
        "chrome",
        "firefox",
        "brave",
        "opera",
        "edge",
        "vivaldi",
        "duckduckgo",
        "browser",
        "kiwi",
    )

    private val READING_TOKENS = listOf(
        "kindle",
        "obsidian",
        "adobe.reader",
        "acrobat",
        "docs",
        "notion",
        "moonreader",
        "epub",
        "pocket",
        "medium",
    )
}

/**
 * Detects rapid left-right shaking while dragging the floating pet.
 */
class ShakeDetector(
    private val minStepPx: Float = 14f,
    private val windowMs: Long = 700L,
    private val reversalsThreshold: Int = 3,
) {
    private var lastDir = 0
    private val reversalTimestamps = ArrayDeque<Long>()

    fun recordDelta(dx: Float, nowMs: Long): Boolean {
        if (abs(dx) < minStepPx) return false
        val dir = if (dx > 0f) 1 else -1
        if (lastDir != 0 && dir != lastDir) {
            reversalTimestamps.addLast(nowMs)
            while (reversalTimestamps.isNotEmpty() && nowMs - reversalTimestamps.first() > windowMs) {
                reversalTimestamps.removeFirst()
            }
            if (reversalTimestamps.size >= reversalsThreshold) {
                reversalTimestamps.clear()
                lastDir = dir
                return true
            }
        }
        lastDir = dir
        return false
    }

    fun reset() {
        lastDir = 0
        reversalTimestamps.clear()
    }
}

/**
 * Detects rapid petting combos (e.g., 3+ taps within 1.5 seconds).
 */
class TapComboDetector(
    private val windowMs: Long = 1500L,
    private val comboThreshold: Int = 3,
) {
    private val tapTimestamps = ArrayDeque<Long>()

    fun recordTap(nowMs: Long): Boolean {
        tapTimestamps.addLast(nowMs)
        while (tapTimestamps.isNotEmpty() && nowMs - tapTimestamps.first() > windowMs) {
            tapTimestamps.removeFirst()
        }
        return if (tapTimestamps.size >= comboThreshold) {
            tapTimestamps.clear()
            true
        } else {
            false
        }
    }

    fun reset() {
        tapTimestamps.clear()
    }
}

/**
 * Prevents repetitive activity triggers from spamming bubbles or animations.
 */
class ReactionCooldownGate {
    private val lastFired = mutableMapOf<ActivityTrigger, Long>()

    fun shouldFire(trigger: ActivityTrigger, cooldownMs: Long, nowMs: Long): Boolean {
        val prev = lastFired[trigger]
        if (prev != null && nowMs - prev < cooldownMs) return false
        lastFired[trigger] = nowMs
        return true
    }

    fun clear() {
        lastFired.clear()
    }
}

/**
 * Zero-permission Android system event observer for charging, low battery, screen unlock,
 * headset plug, network availability, and music playback.
 */
class DeviceEventObserver(
    private val context: Context,
    private val onTrigger: (ActivityTrigger) -> Unit,
) {
    private var started = false
    private var hadNetworkLoss = false
    private var receiver: BroadcastReceiver? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (started) return
        started = true

        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_POWER_CONNECTED -> onTrigger(ActivityTrigger.CHARGING)
                    Intent.ACTION_POWER_DISCONNECTED -> onTrigger(ActivityTrigger.UNPLUGGED)
                    Intent.ACTION_BATTERY_LOW -> onTrigger(ActivityTrigger.LOW_BATTERY)
                    Intent.ACTION_USER_PRESENT -> onTrigger(ActivityTrigger.SCREEN_UNLOCK)
                    Intent.ACTION_HEADSET_PLUG -> {
                        if (intent.getIntExtra("state", 0) == 1) {
                            onTrigger(ActivityTrigger.MUSIC_PLAYING)
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_HEADSET_PLUG)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(rx, filter)
            }
            receiver = rx
        }

        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    hadNetworkLoss = true
                    onTrigger(ActivityTrigger.NETWORK_OFFLINE)
                }

                override fun onAvailable(network: Network) {
                    if (hadNetworkLoss) {
                        hadNetworkLoss = false
                        onTrigger(ActivityTrigger.NETWORK_ONLINE)
                    }
                }
            }
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        }
    }

    fun checkMusicPlaying(): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.isMusicActive
        }.getOrDefault(false)
    }

    fun stop() {
        if (!started) return
        started = false
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        networkCallback?.let { cb ->
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
    }
}
