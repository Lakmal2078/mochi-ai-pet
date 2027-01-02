package com.mochipet.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import com.mochipet.ui.theme.isReducedMotionEnabled
import com.mochipet.MainActivity
import com.mochipet.MiniChatActivity
import com.mochipet.MochiApplication
import com.mochipet.ai.HybridAiEngine
import com.mochipet.data.PetStore
import com.mochipet.emotion.EmotionEngine
import com.mochipet.firebase.FirebaseAuthManager
import com.mochipet.firebase.FirestoreRepository
import com.mochipet.gamification.GamificationAction
import com.mochipet.gamification.GamificationEngine
import com.mochipet.model.ActivityTrigger
import com.mochipet.model.AnimationMode
import com.mochipet.model.AppSettings
import com.mochipet.model.ExtendedAnimState
import com.mochipet.model.PetAction
import com.mochipet.model.PetPackManifest
import com.mochipet.sprite.ExtendedSpriteRenderer
import com.mochipet.sprite.SpriteSheetMath
import com.mochipet.sprite.SpriteSheetRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.ceil

data class BubbleWindowGeometry(
    val windowWidth: Int,
    val windowHeight: Int,
    val windowX: Int,
    val windowY: Int,
    val bubbleWidth: Int,
    val bubbleHeight: Int,
    val bubbleAreaHeight: Int,
    val petSizePx: Int,
)

/**
 * Pure Kotlin layout calculator for the dynamically expanding speech bubble overlay.
 * Preserves the pet sprite's bottom-center anchor while expanding upward/outward to fit text.
 */
object SpeechBubbleLayoutMath {
    const val DEFAULT_MAX_CHARS = 220

    fun sanitizeBubbleText(raw: String, maxChars: Int = DEFAULT_MAX_CHARS): String {
        val normalized = raw
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.length <= maxChars) return normalized
        return normalized.take((maxChars - 1).coerceAtLeast(1)).trimEnd() + "…"
    }

    fun durationTicksForText(text: String, baseDurationTicks: Int): Int {
        val extra = (text.length / 4).coerceAtLeast(0)
        return (baseDurationTicks + 14 + extra).coerceIn(28, 72)
    }

    fun computeGeometry(
        petSizePx: Int,
        currentX: Int,
        currentY: Int,
        currentWidth: Int,
        currentHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        measuredTextWidth: Int,
        measuredTextHeight: Int,
        horizontalPadPx: Int,
        verticalPadPx: Int,
        minBubbleWidthPx: Int,
        maxBubbleWidthPx: Int,
        minBubbleHeightPx: Int,
        tailHeightPx: Int,
        bubbleGapPx: Int,
        outerMarginPx: Int,
    ): BubbleWindowGeometry {
        val safePetSize = petSizePx.coerceAtLeast(1)
        val hasBubble = measuredTextWidth > 0 && measuredTextHeight > 0

        val bubbleWidth: Int
        val bubbleHeight: Int
        val bubbleAreaHeight: Int
        val newWidth: Int
        val newHeight: Int

        if (!hasBubble) {
            bubbleWidth = 0
            bubbleHeight = 0
            bubbleAreaHeight = 0
            newWidth = safePetSize
            newHeight = safePetSize
        } else {
            val safeMaxW = maxBubbleWidthPx.coerceAtLeast(minBubbleWidthPx)
            bubbleWidth = (measuredTextWidth + horizontalPadPx).coerceIn(minBubbleWidthPx, safeMaxW)
            bubbleHeight = (measuredTextHeight + verticalPadPx).coerceAtLeast(minBubbleHeightPx)
            bubbleAreaHeight = bubbleHeight + tailHeightPx + bubbleGapPx + outerMarginPx
            newWidth = maxOf(safePetSize, bubbleWidth + outerMarginPx * 2)
            newHeight = safePetSize + bubbleAreaHeight
        }

        // Preserve pet's bottom-center anchor across bubble expand/collapse transitions
        val prevCenterX = currentX + currentWidth / 2
        val prevBottomY = currentY + currentHeight
        val targetX = prevCenterX - newWidth / 2
        val targetY = prevBottomY - newHeight

        val (clampedX, clampedY) = OverlayBoundsMath.clampPosition(
            targetX,
            targetY,
            newWidth,
            newHeight,
            screenWidth,
            screenHeight,
        )

        return BubbleWindowGeometry(
            windowWidth = newWidth,
            windowHeight = newHeight,
            windowX = clampedX,
            windowY = clampedY,
            bubbleWidth = bubbleWidth,
            bubbleHeight = bubbleHeight,
            bubbleAreaHeight = bubbleAreaHeight,
            petSizePx = safePetSize,
        )
    }
}

object OverlayBoundsMath {
    fun clampPosition(
        x: Int,
        y: Int,
        viewWidth: Int,
        viewHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
    ): Pair<Int, Int> {
        val maxX = (screenWidth - viewWidth).coerceAtLeast(0)
        val maxY = (screenHeight - viewHeight).coerceAtLeast(0)
        return Pair(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
    }
}

class PetOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var petStore: PetStore
    private val aiEngine = HybridAiEngine()
    private val authManager by lazy { FirebaseAuthManager() }
    private val firestoreRepo by lazy { FirestoreRepository() }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var overlayView: FloatingPetView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var quickMenuView: View? = null
    private val quickMenuDismissRunnable = Runnable { dismissQuickMenu() }
    private val handler = Handler(Looper.getMainLooper())
    private var isRunningLoop = false

    private var deviceEventObserver: DeviceEventObserver? = null
    private val cooldownGate = ReactionCooldownGate()
    private val stateMachine = PetStateMachine(initialNowMs = SystemClock.elapsedRealtime())
    private val agentReducer = AgentEventBridgeReducer()
    private var reactionSeed = 0
    private var autonomousSeed = 0
    private var lastObservedCategory: AppCategory = AppCategory.OTHER
    private var lastInteractionMs: Long = System.currentTimeMillis()

    private fun buildStateMachineConfig(settings: AppSettings): PetStateMachineConfig {
        return PetStateMachineConfig(
            boredAfterMs = settings.idleBoredMinutes * 60_000L,
            coffeeAfterMs = settings.idleCoffeeMinutes * 60_000L,
            sleepingAfterMs = settings.idleSleepingMinutes * 60_000L,
            breakReminderEnabled = settings.breakReminderEnabled,
            breakReminderMs = settings.breakReminderMinutes * 60_000L,
            animationMode = settings.animationMode,
            smartActivityEnabled = settings.appAwareReactions,
            aiAgentReactionsEnabled = settings.aiAgentReactions,
        )
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRunningLoop) return
            val monoNow = SystemClock.elapsedRealtime()
            val snap = stateMachine.evaluate(monoNow)
            overlayView?.tick(snap, monoNow)
            handler.postDelayed(this, 110L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        petStore = PetStore(this)
        stateMachine.updateConfig(buildStateMachineConfig(petStore.loadSettings()))
        startForeground(NOTIFICATION_ID, buildNotification())
        attachOverlay()
        isRunningLoop = true
        handler.post(tickRunnable)
        configureActivityObservers()
        startPeriodicSyncLoop()
        startActivityPollingLoop()
    }

    private fun configureActivityObservers() {
        val settings = petStore.loadSettings()
        if (settings.deviceEventReactions) {
            if (deviceEventObserver == null) {
                deviceEventObserver = DeviceEventObserver(this) { trigger ->
                    val cooldown = when (trigger) {
                        ActivityTrigger.MUSIC_PLAYING -> 120_000L
                        ActivityTrigger.SCREEN_UNLOCK -> 30_000L
                        ActivityTrigger.NETWORK_OFFLINE, ActivityTrigger.NETWORK_ONLINE -> 20_000L
                        else -> 5_000L
                    }
                    if (cooldownGate.shouldFire(trigger, cooldown, System.currentTimeMillis())) {
                        handler.post { dispatchTrigger(trigger) }
                    }
                }
            }
            deviceEventObserver?.start()
        } else {
            deviceEventObserver?.stop()
        }
    }

    private fun startActivityPollingLoop() {
        serviceScope.launch {
            var pollStep = 0
            while (isActive) {
                delay(6_000L)
                pollStep++
                val settings = petStore.loadSettings()
                val now = System.currentTimeMillis()

                // Periodic music playback detection (every ~18s)
                if (settings.deviceEventReactions && pollStep % 3 == 0) {
                    val isMusic = deviceEventObserver?.checkMusicPlaying() == true
                    if (isMusic && cooldownGate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 180_000L, now)) {
                        handler.post { dispatchTrigger(ActivityTrigger.MUSIC_PLAYING) }
                    }
                }

                // Autonomous companion behavior check (every ~72s)
                if (settings.autoWalk && pollStep % 12 == 0) {
                    val state = petStore.loadState()
                    val decayedEmotions = EmotionEngine.applyTimeDecay(state.emotions, now)
                    val decayedState = state.copy(
                        mood = decayedEmotions.primaryEmotion.wireKey,
                        energy = decayedEmotions.energy,
                        affection = decayedEmotions.affection,
                        emotions = decayedEmotions,
                    )
                    if (decayedState != state) {
                        petStore.saveState(decayedState)
                    }
                    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                    val idleMs = (now - lastInteractionMs).coerceAtLeast(0L)
                    val pack = petStore.getPetPack(decayedState.activePetId)
                    val decision = PetBehaviorEngine.decideNextBehavior(
                        state = decayedState,
                        pack = pack,
                        hourOfDay = hour,
                        idleMs = idleMs,
                        seed = autonomousSeed++,
                    )
                    if (decision.bubble != null) {
                        handler.post {
                            overlayView?.triggerReaction(decision.action, decision.bubble, decision.durationTicks)
                        }
                    }
                }

                // Opt-in foreground app awareness (persistent context-aware activity states)
                if (settings.appAwareReactions && AppUsageMonitor.hasUsageAccess(this@PetOverlayService)) {
                    val fg = AppUsageMonitor.detectForegroundApp(this@PetOverlayService)
                    if (fg != null) {
                        val (pkg, isGame) = fg
                        val category = ActivityMapper.classifyPackage(pkg, isGame)
                        val extState = ActivityMapper.extendedStateForAppCategory(category)
                        if (category != AppCategory.OTHER && extState != null) {
                            val monoNow = SystemClock.elapsedRealtime()
                            stateMachine.pushEvent(
                                PetActivityEvent(
                                    state = extState,
                                    source = ActivitySource.USER_ACTIVITY,
                                    persistent = true,
                                    label = extState.label,
                                    timestampMs = monoNow,
                                ),
                                nowMs = monoNow,
                            )
                            if (category != lastObservedCategory) {
                                lastObservedCategory = category
                                val trigger = ActivityMapper.triggerForAppCategory(category)
                                if (trigger != null && cooldownGate.shouldFire(trigger, 90_000L, now)) {
                                    handler.post { dispatchTrigger(trigger) }
                                }
                            }
                        } else if (category == AppCategory.OTHER) {
                            lastObservedCategory = AppCategory.OTHER
                            stateMachine.clearUserActivity()
                        }
                    }
                } else {
                    stateMachine.clearUserActivity()
                }
            }
        }
    }

    private fun startPeriodicSyncLoop() {
        serviceScope.launch {
            while (isActive) {
                delay(60_000L)
                val uid = runCatching { authManager.currentUser?.uid }.getOrNull()
                if (uid != null) {
                    val localMsgs = petStore.loadMessages()
                    val lastTs = localMsgs.maxOfOrNull { it.createdAt } ?: 0L
                    firestoreRepo.saveMessagesBatch(uid, localMsgs.takeLast(30))
                    val snap = firestoreRepo.pullFullSnapshot(uid, since = lastTs).getOrNull()
                    if (snap != null) {
                        val localState = petStore.loadState()
                        val remoteState = snap.state
                        if (remoteState != null && remoteState.updatedAt > localState.updatedAt) {
                            petStore.saveState(remoteState)
                        } else {
                            firestoreRepo.pushPetState(uid, localState)
                        }
                        if (snap.messages.isNotEmpty()) {
                            val merged = (localMsgs + snap.messages).distinctBy { it.id }.sortedBy { it.createdAt }
                            petStore.saveMessages(merged)
                            val newest = snap.messages.lastOrNull { it.role == "assistant" }
                            if (newest != null) {
                                handler.post {
                                    val action = SpriteSheetMath.actionForMood(newest.moodTag ?: "happy")
                                    overlayView?.triggerReaction(action, newest.content, durationTicks = 20)
                                }
                            }
                        }
                        if (snap.memories.isNotEmpty()) {
                            petStore.saveMemories(snap.memories)
                        }
                    }
                    continue
                }

                val settings = petStore.loadSettings()
                if (settings.syncServerUrl.isNotBlank() && settings.syncToken.isNotBlank()) {
                    val localMsgs = petStore.loadMessages()
                    val lastTs = localMsgs.maxOfOrNull { it.createdAt } ?: 0L
                    aiEngine.pushOfflineMessages(localMsgs, settings)
                    val snap = aiEngine.pullSync(settings, since = lastTs)
                    if (snap != null) {
                        snap.state?.let { petStore.saveState(it) }
                        if (snap.messages.isNotEmpty()) {
                            val merged = (localMsgs + snap.messages).distinctBy { it.id }.sortedBy { it.createdAt }
                            petStore.saveMessages(merged)
                            val newest = snap.messages.lastOrNull { it.role == "assistant" }
                            if (newest != null) {
                                handler.post {
                                    val action = SpriteSheetMath.actionForMood(newest.moodTag ?: "happy")
                                    overlayView?.triggerReaction(action, newest.content, durationTicks = 20)
                                }
                            }
                        }
                        if (snap.memories.isNotEmpty()) {
                            petStore.saveMemories(snap.memories)
                        }
                    }
                }
            }
        }
    }

    private fun dispatchTrigger(trigger: ActivityTrigger) {
        val now = System.currentTimeMillis()
        lastInteractionMs = now
        val state = petStore.loadState()
        val pack = petStore.getPetPack(state.activePetId)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val monoNow = SystemClock.elapsedRealtime()
        val outcome = ActivityMapper.reactionFor(trigger, pack, seed = reactionSeed++, hourOfDay = hour)
        val extState = ActivityMapper.extendedStateForTrigger(trigger, hourOfDay = hour)

        when (trigger) {
            ActivityTrigger.TAP -> stateMachine.recordUserInteraction("pet", monoNow)
            ActivityTrigger.PETTING -> {
                stateMachine.pushEvent(
                    PetActivityEvent(
                        state = ExtendedAnimState.DELIGHTED,
                        source = ActivitySource.INTERACTION,
                        persistent = false,
                        durationMs = 2400L,
                        label = "Delighted",
                        timestampMs = monoNow,
                    ),
                    nowMs = monoNow,
                )
            }
            ActivityTrigger.SHAKE_DIZZY -> stateMachine.recordUserInteraction("hurt", monoNow)
            ActivityTrigger.SCREEN_UNLOCK -> stateMachine.notifyUserReturned(hour, monoNow)
            ActivityTrigger.LOW_BATTERY -> stateMachine.pushEvent(
                PetActivityEvent(ExtendedAnimState.TIRED, ActivitySource.DEVICE, persistent = true, durationMs = 5 * 60_000L, timestampMs = monoNow),
                nowMs = monoNow,
            )
            ActivityTrigger.NETWORK_OFFLINE -> stateMachine.pushEvent(
                PetActivityEvent(ExtendedAnimState.DISCONNECTED, ActivitySource.DEVICE, persistent = true, durationMs = 60_000L, timestampMs = monoNow),
                nowMs = monoNow,
            )
            ActivityTrigger.APP_CODING,
            ActivityTrigger.APP_MEDIA,
            ActivityTrigger.APP_MESSAGING,
            ActivityTrigger.APP_GAMING,
            ActivityTrigger.APP_BROWSING,
            ActivityTrigger.APP_READING -> stateMachine.pushEvent(
                PetActivityEvent(extState, ActivitySource.USER_ACTIVITY, persistent = true, label = extState.label, timestampMs = monoNow),
                nowMs = monoNow,
            )
            else -> stateMachine.pushEvent(
                PetActivityEvent(
                    state = extState,
                    source = ActivitySource.INTERACTION,
                    persistent = false,
                    durationMs = outcome.durationTicks * 110L,
                    label = extState.label,
                    timestampMs = monoNow,
                ),
                nowMs = monoNow,
            )
        }

        val nextEmotions = EmotionEngine.applyInteraction(state.emotions, trigger, now)
        val baseUpdated = state.copy(
            mood = nextEmotions.primaryEmotion.wireKey,
            energy = nextEmotions.energy,
            affection = nextEmotions.affection,
            emotions = nextEmotions,
            updatedAt = now,
        )
        val gAction = when (trigger) {
            ActivityTrigger.FEED -> GamificationAction.FEED
            ActivityTrigger.PLAY, ActivityTrigger.SPECIAL -> GamificationAction.PLAY
            ActivityTrigger.WORK -> GamificationAction.WORK
            ActivityTrigger.SLEEP -> GamificationAction.SLEEP
            ActivityTrigger.CELEBRATE -> GamificationAction.CELEBRATE
            else -> GamificationAction.PET
        }
        val updated = GamificationEngine.applyAction(
            state = baseUpdated,
            action = gAction,
            totalMemoriesCount = petStore.loadMemories().size,
        ).updatedState
        petStore.saveState(updated)
        if (!ActivityMapper.isLocalOnlyActivityTrigger(trigger)) {
            serviceScope.launch {
                val uid = runCatching { authManager.currentUser?.uid }.getOrNull()
                if (uid != null) firestoreRepo.pushPetState(uid, updated)
            }
        }
        overlayView?.triggerReaction(outcome.action, outcome.bubble, outcome.durationTicks)
        val settings = petStore.loadSettings()
        if (settings.voiceAutoSpeakOverlay) {
            runCatching {
                (application as? MochiApplication)?.container?.voiceManager
                    ?.speak(outcome.bubble, pack.voice, settings.voiceLocale)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                dismissQuickMenu()
                stateMachine.updateConfig(buildStateMachineConfig(petStore.loadSettings()))
                applyOverlaySizeAndBounds()
                overlayView?.reloadPet()
                configureActivityObservers()
                updateNotification()
            }
            ACTION_CLEAR_ACTIVITY -> {
                stateMachine.clearLocalActivity(SystemClock.elapsedRealtime())
                lastObservedCategory = AppCategory.OTHER
            }
            ACTION_AGENT_EVENT -> {
                val rawJson = intent.getStringExtra(EXTRA_AGENT_EVENT_JSON)
                if (!rawJson.isNullOrBlank() && petStore.loadSettings().aiAgentReactions) {
                    val monoNow = SystemClock.elapsedRealtime()
                    val parsed = NormalizedAgentEvent.parseJson(rawJson)
                    val actEv = parsed?.let { agentReducer.toActivityEvent(it, monoNow) }
                    if (actEv != null) {
                        stateMachine.pushEvent(actEv, nowMs = monoNow)
                    }
                }
            }
            ACTION_REACT -> {
                val bubble = intent.getStringExtra(EXTRA_BUBBLE)
                val actionName = intent.getStringExtra(EXTRA_PET_ACTION)
                val action = runCatching { PetAction.valueOf(actionName ?: "") }.getOrNull()
                overlayView?.triggerReaction(action ?: PetAction.WAVE, bubble, durationTicks = 20)
            }
            ACTION_TRIGGER -> {
                val triggerName = intent.getStringExtra(EXTRA_ACTIVITY_TRIGGER)
                val trigger = runCatching { ActivityTrigger.valueOf(triggerName ?: "") }.getOrNull()
                if (trigger != null) dispatchTrigger(trigger)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunningLoop = false
        handler.removeCallbacks(tickRunnable)
        deviceEventObserver?.stop()
        deviceEventObserver = null
        dismissQuickMenu()
        serviceScope.cancel()
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
            view.release()
        }
        overlayView = null
        isServiceRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun computePetSizePx(): Int {
        val settings = petStore.loadSettings()
        val density = resources.displayMetrics.density
        return (140 * density * settings.overlayScale.coerceIn(0.6f, 2.0f)).toInt()
    }

    private fun applyOverlaySizeAndBounds() {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        val petSizePx = computePetSizePx()
        view.updatePetSize(petSizePx)
        val (bubbleW, bubbleH) = view.currentBubblePixelSize()
        applyWindowGeometryForBubble(petSizePx, bubbleW, bubbleH, params, view)
    }

    private fun applyWindowGeometryForBubble(
        petSizePx: Int,
        bubbleTextW: Int,
        bubbleTextH: Int,
        params: WindowManager.LayoutParams,
        view: FloatingPetView,
    ) {
        val dm = resources.displayMetrics
        val density = dm.density
        val padH = (24 * density).toInt()
        val padV = (16 * density).toInt()
        val tailH = (8 * density).toInt()
        val gap = (4 * density).toInt()
        val margin = (6 * density).toInt()
        val minBubbleW = maxOf((112 * density).toInt(), (petSizePx * 0.85f).toInt())
        val maxBubbleW = minOf((272 * density).toInt(), (dm.widthPixels * 0.82f).toInt()).coerceAtLeast(minBubbleW)
        val minBubbleH = (34 * density).toInt()

        val geom = SpeechBubbleLayoutMath.computeGeometry(
            petSizePx = petSizePx,
            currentX = params.x,
            currentY = params.y,
            currentWidth = params.width,
            currentHeight = params.height,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            measuredTextWidth = bubbleTextW,
            measuredTextHeight = bubbleTextH,
            horizontalPadPx = padH,
            verticalPadPx = padV,
            minBubbleWidthPx = minBubbleW,
            maxBubbleWidthPx = maxBubbleW,
            minBubbleHeightPx = minBubbleH,
            tailHeightPx = tailH,
            bubbleGapPx = gap,
            outerMarginPx = margin,
        )

        view.applyBubbleGeometry(geom)
        if (params.width != geom.windowWidth ||
            params.height != geom.windowHeight ||
            params.x != geom.windowX ||
            params.y != geom.windowY
        ) {
            params.width = geom.windowWidth
            params.height = geom.windowHeight
            params.x = geom.windowX
            params.y = geom.windowY
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun attachOverlay() {
        val petSizePx = computePetSizePx()

        val params = WindowManager.LayoutParams(
            petSizePx,
            petSizePx,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80
            y = 320
        }

        val view = FloatingPetView(
            context = this,
            petStore = petStore,
            initialPetSizePx = petSizePx,
            onMove = { dx, dy ->
                val dm = resources.displayMetrics
                val targetX = params.x + dx
                val targetY = params.y + dy
                val (cx, cy) = OverlayBoundsMath.clampPosition(
                    targetX,
                    targetY,
                    params.width,
                    params.height,
                    dm.widthPixels,
                    dm.heightPixels,
                )
                val hitHorizontalEdge = (cx != targetX)
                params.x = cx
                params.y = cy
                runCatching { windowManager.updateViewLayout(overlayView, params) }
                hitHorizontalEdge
            },
            onBubbleMeasured = { textW, textH ->
                val v = overlayView ?: return@FloatingPetView
                applyWindowGeometryForBubble(computePetSizePx(), textW, textH, params, v)
            },
            onDoubleTap = {
                dismissQuickMenu()
                openMiniChat()
            },
            onLongPress = {
                dispatchTrigger(ActivityTrigger.LONG_PRESS)
                showQuickCareMenu()
            },
            onGestureTrigger = { trigger ->
                dispatchTrigger(trigger)
            },
        )

        layoutParams = params
        overlayView = view
        windowManager.addView(view, params)
    }

    private fun openMiniChat() {
        val miniChatIntent = Intent(this, MiniChatActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(miniChatIntent)
    }

    private fun cycleToNextPet() {
        val packs = petStore.listPetPacks()
        if (packs.size <= 1) return
        val state = petStore.loadState()
        val idx = packs.indexOfFirst { it.id == state.activePetId }
        val next = packs[(idx + 1) % packs.size]
        petStore.saveState(
            state.copy(
                activePetId = next.id,
                petName = next.shortName,
                mood = "happy",
                updatedAt = System.currentTimeMillis(),
            ),
        )
        overlayView?.reloadPet()
        overlayView?.triggerReaction(PetAction.WAVE, next.personality.intro, durationTicks = 22)
        val settings = petStore.loadSettings()
        if (settings.voiceAutoSpeakOverlay) {
            runCatching {
                (application as? MochiApplication)?.container?.voiceManager
                    ?.speak(next.personality.intro, next.voice, settings.voiceLocale)
            }
        }
        updateNotification()
    }

    private fun showQuickCareMenu() {
        dismissQuickMenu()
        val anchor = layoutParams ?: return
        val density = resources.displayMetrics.density
        val activePack = petStore.getPetPack(petStore.loadState().activePetId)
        val borderColor = runCatching { Color.parseColor(activePack.themeColor) }
            .getOrDefault(Color.parseColor("#F2B8C1"))

        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padH = (8 * density).toInt()
            val padV = (6 * density).toInt()
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                setColor(Color.argb(246, 255, 250, 247))
                cornerRadius = 24f * density
                setStroke((2 * density).toInt(), borderColor)
            }
        }

        val items = listOf(
            Triple(activePack.specialAction.emoji, activePack.specialAction.label) { dispatchTrigger(ActivityTrigger.SPECIAL) },
            Triple("🍙", "Feed companion") { dispatchTrigger(ActivityTrigger.FEED) },
            Triple("🎾", "Play with companion") { dispatchTrigger(ActivityTrigger.PLAY) },
            Triple("💻", "Work with companion") { dispatchTrigger(ActivityTrigger.WORK) },
            Triple("💤", "Let companion rest") { dispatchTrigger(ActivityTrigger.SLEEP) },
            Triple("🐾", "Switch companion pack") { cycleToNextPet() },
            Triple("💬", "Open quick chat") { openMiniChat() },
            Triple("✕", "Close care menu") { /* dismiss only */ },
        )

        val minTouchPx = (48 * density).toInt()
        items.forEach { (emoji, label, action) ->
            val btn = Button(this).apply {
                text = emoji
                contentDescription = label
                textSize = 18f
                setTextColor(Color.parseColor("#493642"))
                background = null
                isAllCaps = false
                minWidth = minTouchPx
                minimumWidth = minTouchPx
                minHeight = minTouchPx
                minimumHeight = minTouchPx
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 0)
                setOnClickListener {
                    dismissQuickMenu()
                    action()
                }
            }
            strip.addView(btn)
        }

        val dm = resources.displayMetrics
        val menuW = WindowManager.LayoutParams.WRAP_CONTENT
        val menuH = WindowManager.LayoutParams.WRAP_CONTENT
        val approxWidth = (items.size * minTouchPx + (16 * density).toInt()).coerceAtMost(dm.widthPixels - 24)
        val approxHeight = minTouchPx + (12 * density).toInt()
        val petSizePx = computePetSizePx()
        val petTopY = anchor.y + anchor.height - petSizePx
        val targetX = (anchor.x + (anchor.width - approxWidth) / 2).coerceIn(12, (dm.widthPixels - approxWidth - 12).coerceAtLeast(12))
        val targetY = (petTopY - approxHeight - (8 * density).toInt()).let { above ->
            if (above < 60) anchor.y + anchor.height + (8 * density).toInt() else above
        }.coerceIn(40, (dm.heightPixels - approxHeight - 40).coerceAtLeast(40))

        val menuParams = WindowManager.LayoutParams(
            menuW,
            menuH,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetX
            y = targetY
        }

        strip.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_OUTSIDE) {
                dismissQuickMenu()
                true
            } else {
                false
            }
        }

        quickMenuView = strip
        runCatching { windowManager.addView(strip, menuParams) }
        val dismissTimeoutMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val am = getSystemService(AccessibilityManager::class.java)
            am?.getRecommendedTimeoutMillis(
                6_000,
                AccessibilityManager.FLAG_CONTENT_ICONS or AccessibilityManager.FLAG_CONTENT_CONTROLS,
            )?.toLong() ?: 6_000L
        } else {
            6_000L
        }
        handler.removeCallbacks(quickMenuDismissRunnable)
        handler.postDelayed(quickMenuDismissRunnable, dismissTimeoutMs)
    }

    private fun dismissQuickMenu() {
        handler.removeCallbacks(quickMenuDismissRunnable)
        quickMenuView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        quickMenuView = null
    }

    private fun updateNotification() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mochi Floating Pet",
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val state = petStore.loadState()
        val openPending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPending = PendingIntent.getService(
            this,
            1,
            Intent(this, PetOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("${state.petName} AI Pet is active 🐾")
            .setContentText("Floating on screen • Double-tap: chat • Hold: care menu")
            .setSmallIcon(android.R.drawable.star_on)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "mochi_pet_overlay_channel"
        private const val NOTIFICATION_ID = 47821
        const val ACTION_STOP = "com.mochipet.ACTION_STOP"
        const val ACTION_RELOAD = "com.mochipet.ACTION_RELOAD"
        const val ACTION_REACT = "com.mochipet.ACTION_REACT"
        const val ACTION_TRIGGER = "com.mochipet.ACTION_TRIGGER"
        const val ACTION_AGENT_EVENT = "com.mochipet.ACTION_AGENT_EVENT"
        const val ACTION_CLEAR_ACTIVITY = "com.mochipet.ACTION_CLEAR_ACTIVITY"
        const val EXTRA_BUBBLE = "extra_bubble"
        const val EXTRA_PET_ACTION = "extra_pet_action"
        const val EXTRA_ACTIVITY_TRIGGER = "extra_activity_trigger"
        const val EXTRA_AGENT_EVENT_JSON = "extra_agent_event_json"

        @Volatile
        var isServiceRunning: Boolean = false
    }
}

private class FloatingPetView(
    context: Context,
    private val petStore: PetStore,
    initialPetSizePx: Int,
    private val onMove: (Int, Int) -> Boolean,
    private val onBubbleMeasured: (Int, Int) -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onGestureTrigger: (ActivityTrigger) -> Unit,
) : View(context) {

    private var extendedRenderer: ExtendedSpriteRenderer? = null
    private var activePack: PetPackManifest = petStore.getPetPack(petStore.loadState().activePetId)
    private var currentAction: PetAction = PetAction.IDLE
    private var currentSnapshot: PetStateSnapshot? = null
    private var lastMonoNowMs: Long = SystemClock.elapsedRealtime()
    private var isWalking: Boolean = false
    private var frameIndex = 0
    private var reactionTicks = 0
    private val pixelArtPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val smoothPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var bubbleText: String? = null
    private var bubbleLayout: StaticLayout? = null
    private var bubbleTicks = 0
    private var measuredTextWidth = 0
    private var measuredTextHeight = 0
    private var petSizePx = initialPetSizePx
    private var bubbleBoxWidth = 0
    private var bubbleBoxHeight = 0
    private var walkDir = 1
    private var tickCounter = 0

    // 16-way look direction overlay state
    private var lookTicks = 0
    private var lookDx = 1f
    private var lookDy = 0f

    // Gesture state
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastTapTime = 0L
    private var isDragging = false
    private var longPressTriggered = false
    private var dragBubbleShown = false

    private val shakeDetector = ShakeDetector()
    private val tapComboDetector = TapComboDetector()
    private val gestureHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        if (!isDragging) {
            longPressTriggered = true
            onLongPress()
        }
    }

    private val bubbleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(246, 255, 250, 247)
    }
    private val bubbleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2B8C1")
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }
    private val bubbleTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#493642")
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            12.5f,
            resources.displayMetrics,
        )
    }
    private val tailPath = Path()
    private val bubbleRect = RectF()
    private val dstRect = Rect()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        reloadPet()
    }

    fun updatePetSize(newPetSizePx: Int) {
        petSizePx = newPetSizePx.coerceAtLeast(1)
        val text = bubbleText
        if (text != null) {
            rebuildBubbleLayout(text)
        }
        invalidate()
    }

    fun currentBubblePixelSize(): Pair<Int, Int> = Pair(measuredTextWidth, measuredTextHeight)

    fun applyBubbleGeometry(geometry: BubbleWindowGeometry) {
        petSizePx = geometry.petSizePx
        bubbleBoxWidth = geometry.bubbleWidth
        bubbleBoxHeight = geometry.bubbleHeight
        invalidate()
    }

    fun reloadPet() {
        extendedRenderer?.recycle()
        val state = petStore.loadState()
        activePack = petStore.getPetPack(state.activePetId)
        extendedRenderer = ExtendedSpriteRenderer.loadForPack(context, activePack)
        contentDescription = "${state.petName} floating companion. Double tap for chat, long press for care menu."
        bubbleBorderPaint.color = runCatching { Color.parseColor(activePack.themeColor) }
            .getOrDefault(Color.parseColor("#F2B8C1"))
        currentAction = SpriteSheetMath.actionForMood(state.mood)
        invalidate()
    }

    fun triggerReaction(action: PetAction, bubble: String?, durationTicks: Int = 18) {
        currentAction = action
        frameIndex = 0
        reactionTicks = durationTicks.coerceAtLeast(8)
        lookTicks = 0
        if (!bubble.isNullOrBlank() && petStore.loadSettings().showBubbles) {
            val clean = SpeechBubbleLayoutMath.sanitizeBubbleText(bubble)
            if (clean.isNotEmpty()) {
                bubbleText = clean
                bubbleTicks = SpeechBubbleLayoutMath.durationTicksForText(clean, durationTicks)
                rebuildBubbleLayout(clean)
                onBubbleMeasured(measuredTextWidth, measuredTextHeight)
            }
        }
        invalidate()
    }

    private fun clearBubble() {
        if (bubbleText == null && bubbleLayout == null) return
        bubbleText = null
        bubbleLayout = null
        measuredTextWidth = 0
        measuredTextHeight = 0
        bubbleBoxWidth = 0
        bubbleBoxHeight = 0
        onBubbleMeasured(0, 0)
    }

    private fun rebuildBubbleLayout(text: String) {
        val dm = resources.displayMetrics
        val density = dm.density
        val padH = (24 * density).toInt()
        val minBubbleW = maxOf((112 * density).toInt(), (petSizePx * 0.85f).toInt())
        val maxBubbleW = minOf((272 * density).toInt(), (dm.widthPixels * 0.82f).toInt()).coerceAtLeast(minBubbleW)
        val maxTextW = (maxBubbleW - padH).coerceAtLeast((64 * density).toInt())

        val desiredSingleLineW = ceil(StaticLayout.getDesiredWidth(text, bubbleTextPaint).toDouble()).toInt().coerceAtLeast(1)
        val initialTextW = minOf(desiredSingleLineW, maxTextW)
        val firstPass = buildStaticLayout(text, initialTextW)

        var maxLineW = 0f
        for (i in 0 until firstPass.lineCount) {
            val w = firstPass.getLineWidth(i)
            if (w > maxLineW) maxLineW = w
        }
        val tightTextW = ceil(maxLineW.toDouble()).toInt().coerceIn(1, maxTextW)
        val finalLayout = if (tightTextW != initialTextW) {
            buildStaticLayout(text, tightTextW)
        } else {
            firstPass
        }

        bubbleLayout = finalLayout
        measuredTextWidth = tightTextW
        measuredTextHeight = finalLayout.height.coerceAtLeast(1)
    }

    private fun buildStaticLayout(text: String, widthPx: Int): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, bubbleTextPaint, widthPx.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.15f)
            .setMaxLines(6)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    fun lookToward(dx: Float, dy: Float, ticks: Int = 12) {
        lookDx = dx
        lookDy = dy
        lookTicks = ticks
        invalidate()
    }

    fun tick(snapshot: PetStateSnapshot? = null, monoNowMs: Long = SystemClock.elapsedRealtime()) {
        currentSnapshot = snapshot
        lastMonoNowMs = monoNowMs
        val settings = petStore.loadSettings()
        val reducedMotion = isReducedMotionEnabled(context) || settings.animationMode != AnimationMode.FULL
        val animDisabled = settings.animationMode == AnimationMode.DISABLED
        tickCounter++
        if (reducedMotion || animDisabled) {
            frameIndex = 0
        } else {
            frameIndex++
        }

        if (bubbleTicks > 0) {
            bubbleTicks--
            if (bubbleTicks == 0) {
                clearBubble()
            }
        }

        if (lookTicks > 0) {
            lookTicks--
        }

        if (isDragging) {
            isWalking = false
            currentAction = PetAction.JUMP
            invalidate()
            return
        }

        val snap = snapshot
        if (reactionTicks > 0) {
            reactionTicks--
            isWalking = false
            if (reactionTicks == 0) {
                currentAction = snap?.v3Action ?: PetAction.IDLE
            }
        } else if (snap != null && snap.state != ExtendedAnimState.IDLE) {
            // Persistent or temporary non-idle state from state machine (coding, testing, sleeping, coffee, etc.)
            isWalking = false
            currentAction = snap.v3Action
        } else if (!reducedMotion && !animDisabled && settings.autoWalk) {
            val cycle = tickCounter % 110
            if (cycle in 65..92) {
                isWalking = true
                currentAction = if (walkDir > 0) PetAction.WALK_RIGHT else PetAction.WALK_LEFT
                val step = activePack.walkSpeed.coerceIn(2, 9)
                val hitEdge = onMove(walkDir * step, 0)
                if (hitEdge) {
                    walkDir = -walkDir
                    currentAction = if (walkDir > 0) PetAction.WALK_RIGHT else PetAction.WALK_LEFT
                }
            } else if (cycle == 93) {
                isWalking = false
                walkDir = -walkDir
                currentAction = PetAction.IDLE
                // Brief curious glance using rows 9-10 when pausing walk
                lookToward(walkDir.toFloat(), -0.35f, ticks = 10)
            } else {
                isWalking = false
                currentAction = PetAction.IDLE
            }
        } else {
            isWalking = false
            currentAction = snap?.v3Action ?: PetAction.IDLE
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val extR = extendedRenderer ?: return
        val density = resources.displayMetrics.density
        val spriteSize = petSizePx.coerceAtMost(minOf(width, height))
        val petLeft = (width - spriteSize) / 2
        val petTop = (height - spriteSize).coerceAtLeast(0)

        val layout = bubbleLayout
        if (layout != null && bubbleBoxWidth > 0 && bubbleBoxHeight > 0) {
            val outerMargin = 6f * density
            val tailH = 8f * density
            val tailHalfW = 7f * density
            val radius = 16f * density

            val bWidth = bubbleBoxWidth.toFloat().coerceAtMost(width - outerMargin * 2f)
            val bHeight = bubbleBoxHeight.toFloat().coerceAtMost((petTop - outerMargin - tailH).coerceAtLeast(24f * density))
            val bLeft = (width - bWidth) / 2f
            val bTop = (petTop - tailH - 4f * density - bHeight).coerceAtLeast(outerMargin)
            val bRight = bLeft + bWidth
            val bBottom = bTop + bHeight

            bubbleRect.set(bLeft, bTop, bRight, bBottom)
            canvas.drawRoundRect(bubbleRect, radius, radius, bubbleBgPaint)
            canvas.drawRoundRect(bubbleRect, radius, radius, bubbleBorderPaint)

            // Draw cute pointer tail connecting bubble to pet
            val cx = width / 2f
            tailPath.reset()
            tailPath.moveTo(cx - tailHalfW, bBottom - 1.5f * density)
            tailPath.lineTo(cx, bBottom + tailH)
            tailPath.lineTo(cx + tailHalfW, bBottom - 1.5f * density)
            tailPath.close()
            canvas.drawPath(tailPath, bubbleBgPaint)

            // Outline only the two outer sides of the pointer tail
            canvas.drawLine(cx - tailHalfW, bBottom, cx, bBottom + tailH, bubbleBorderPaint)
            canvas.drawLine(cx, bBottom + tailH, cx + tailHalfW, bBottom, bubbleBorderPaint)

            val textX = bLeft + (bWidth - layout.width) / 2f
            val textY = bTop + (bHeight - layout.height) / 2f
            canvas.save()
            canvas.translate(textX, textY)
            layout.draw(canvas)
            canvas.restore()
        }

        val snap = currentSnapshot
        val drawFrame = when {
            lookTicks > 0 && reactionTicks == 0 && !isDragging -> extR.getLookFrame(lookDx, lookDy)
            isWalking || isDragging -> extR.getV3ActionFrame(currentAction, frameIndex)
            snap != null && extR.supportsState(snap.state) -> {
                val elapsed = (lastMonoNowMs - snap.sinceMs).coerceAtLeast(0L)
                val reduced = isReducedMotionEnabled(context) || snap.reducedMotion
                extR.getFrame(snap.state, elapsed, frameIndex, reduced)
            }
            else -> extR.getV3ActionFrame(currentAction, frameIndex)
        } ?: return

        val src = drawFrame.sourceRect
        if (src.width() > 0 && src.height() > 0) {
            val scale = minOf(spriteSize.toFloat() / src.width(), spriteSize.toFloat() / src.height())
            val dw = (src.width() * scale).toInt().coerceAtLeast(1)
            val dh = (src.height() * scale).toInt().coerceAtLeast(1)
            val left = petLeft + (spriteSize - dw) / 2
            val top = petTop + (spriteSize - dh)
            dstRect.set(left, top, left + dw, top + dh)
            canvas.drawBitmap(drawFrame.bitmap, src, dstRect, if (drawFrame.isPixelArt) pixelArtPaint else smoothPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val now = System.currentTimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.rawX
                lastTouchY = event.rawY
                downRawX = event.rawX
                downRawY = event.rawY
                isDragging = false
                longPressTriggered = false
                dragBubbleShown = false
                shakeDetector.reset()
                // Brief eye-track toward touch point inside pet bounds
                lookToward(event.x - width / 2f, event.y - height / 2f, ticks = 8)
                gestureHandler.removeCallbacks(longPressRunnable)
                gestureHandler.postDelayed(longPressRunnable, 520L)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - lastTouchX).toInt()
                val dy = (event.rawY - lastTouchY).toInt()
                val totalMoved = abs(event.rawX - downRawX) + abs(event.rawY - downRawY)
                if (totalMoved > 18f) {
                    gestureHandler.removeCallbacks(longPressRunnable)
                    if (!isDragging) {
                        isDragging = true
                        if (!dragBubbleShown) {
                            dragBubbleShown = true
                            onGestureTrigger(ActivityTrigger.DRAG)
                        }
                    }
                }
                if (abs(dx) > 1 || abs(dy) > 1) {
                    onMove(dx, dy)
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    if (isDragging && shakeDetector.recordDelta(dx.toFloat(), now)) {
                        isDragging = false
                        onGestureTrigger(ActivityTrigger.SHAKE_DIZZY)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gestureHandler.removeCallbacks(longPressRunnable)
                val wasDragging = isDragging
                isDragging = false
                shakeDetector.reset()

                if (event.actionMasked == MotionEvent.ACTION_UP && !wasDragging && !longPressTriggered) {
                    val moved = abs(event.rawX - downRawX) + abs(event.rawY - downRawY)
                    if (moved < 18f) {
                        if (tapComboDetector.recordTap(now)) {
                            onGestureTrigger(ActivityTrigger.PETTING)
                            lastTapTime = 0L
                        } else if (now - lastTapTime < 340L) {
                            tapComboDetector.reset()
                            lastTapTime = 0L
                            onDoubleTap()
                        } else {
                            onGestureTrigger(ActivityTrigger.TAP)
                            lastTapTime = now
                        }
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun release() {
        gestureHandler.removeCallbacks(longPressRunnable)
        extendedRenderer?.recycle()
        extendedRenderer = null
    }
}
