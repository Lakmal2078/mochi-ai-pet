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
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.mochipet.MainActivity
import com.mochipet.MiniChatActivity
import com.mochipet.ai.HybridAiEngine
import com.mochipet.data.PetStore
import com.mochipet.model.PetAction
import com.mochipet.sprite.SpriteSheetMath
import com.mochipet.sprite.SpriteSheetRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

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
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var overlayView: FloatingPetView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var isRunningLoop = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRunningLoop) return
            overlayView?.tick()
            handler.postDelayed(this, 130L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        petStore = PetStore(this)
        startForeground(NOTIFICATION_ID, buildNotification())
        attachOverlay()
        isRunningLoop = true
        handler.post(tickRunnable)
        startPeriodicSyncLoop()
    }

    private fun startPeriodicSyncLoop() {
        serviceScope.launch {
            while (isActive) {
                delay(60_000L)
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
                                    overlayView?.triggerReaction(PetAction.WAVE, newest.content)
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                applyOverlaySizeAndBounds()
                overlayView?.reloadPet()
            }
            ACTION_REACT -> {
                val bubble = intent.getStringExtra(EXTRA_BUBBLE)
                val actionName = intent.getStringExtra(EXTRA_PET_ACTION)
                val action = runCatching { PetAction.valueOf(actionName ?: "") }.getOrNull()
                overlayView?.triggerReaction(action ?: PetAction.WAVE, bubble)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunningLoop = false
        handler.removeCallbacks(tickRunnable)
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

    private fun computeOverlayDimensions(): Pair<Int, Int> {
        val settings = petStore.loadSettings()
        val density = resources.displayMetrics.density
        val sizePx = (140 * density * settings.overlayScale.coerceIn(0.6f, 2.0f)).toInt()
        val bubbleExtra = (44 * density).toInt()
        return Pair(sizePx, sizePx + bubbleExtra)
    }

    private fun applyOverlaySizeAndBounds() {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        val (w, h) = computeOverlayDimensions()
        val dm = resources.displayMetrics
        params.width = w
        params.height = h
        val (cx, cy) = OverlayBoundsMath.clampPosition(params.x, params.y, w, h, dm.widthPixels, dm.heightPixels)
        params.x = cx
        params.y = cy
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun attachOverlay() {
        val (widthPx, heightPx) = computeOverlayDimensions()

        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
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
            onDoubleTap = {
                val miniChatIntent = Intent(this, MiniChatActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(miniChatIntent)
            },
        )

        layoutParams = params
        overlayView = view
        windowManager.addView(view, params)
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
            .setContentTitle("Mochi AI Pet ක්‍රියාත්මකයි 🐾")
            .setContentText("තිරය මත මෝචි පාවෙමින් සිටී • Chat කිරීමට double-tap කරන්න")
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
        const val EXTRA_BUBBLE = "extra_bubble"
        const val EXTRA_PET_ACTION = "extra_pet_action"

        @Volatile
        var isServiceRunning: Boolean = false
    }
}

private class FloatingPetView(
    context: Context,
    private val petStore: PetStore,
    private val onMove: (Int, Int) -> Boolean,
    private val onDoubleTap: () -> Unit,
) : View(context) {

    private var renderer: SpriteSheetRenderer? = null
    private var currentAction: PetAction = PetAction.IDLE
    private var frameIndex = 0
    private var reactionTicks = 0
    private var bubbleText: String? = null
    private var bubbleTicks = 0
    private var walkDir = 1
    private var tickCounter = 0

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastTapTime = 0L

    private val bubbleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(238, 255, 250, 247)
    }
    private val bubbleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2B8C1")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#493642")
        textSize = 12f * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
    }
    private val dstRect = Rect()

    init {
        reloadPet()
    }

    fun reloadPet() {
        renderer?.recycle()
        val state = petStore.loadState()
        renderer = SpriteSheetRenderer.loadForPet(context, state.activePetId)
        currentAction = SpriteSheetMath.actionForMood(state.mood)
        invalidate()
    }

    fun triggerReaction(action: PetAction, bubble: String?) {
        currentAction = action
        frameIndex = 0
        reactionTicks = 14
        if (!bubble.isNullOrBlank() && petStore.loadSettings().showBubbles) {
            bubbleText = bubble.take(42)
            bubbleTicks = 28
        }
        invalidate()
    }

    fun tick() {
        tickCounter++
        frameIndex++

        if (bubbleTicks > 0) {
            bubbleTicks--
            if (bubbleTicks == 0) bubbleText = null
        }

        if (reactionTicks > 0) {
            reactionTicks--
            if (reactionTicks == 0) {
                currentAction = PetAction.IDLE
            }
        } else if (petStore.loadSettings().autoWalk) {
            // Gentle periodic roaming with edge bounce
            val cycle = tickCounter % 90
            if (cycle in 60..84) {
                currentAction = if (walkDir > 0) PetAction.WALK_RIGHT else PetAction.WALK_LEFT
                val hitEdge = onMove(walkDir * 4, 0)
                if (hitEdge) {
                    walkDir = -walkDir
                    currentAction = if (walkDir > 0) PetAction.WALK_RIGHT else PetAction.WALK_LEFT
                }
            } else if (cycle == 85) {
                walkDir = -walkDir
                currentAction = PetAction.IDLE
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = renderer ?: return
        val topOffset = (40 * resources.displayMetrics.density).toInt()

        bubbleText?.let { text ->
            val rect = RectF(6f, 4f, width - 6f, topOffset - 4f)
            canvas.drawRoundRect(rect, 22f, 22f, bubbleBgPaint)
            canvas.drawRoundRect(rect, 22f, 22f, bubbleBorderPaint)
            val textY = rect.centerY() - (bubbleTextPaint.descent() + bubbleTextPaint.ascent()) / 2f
            canvas.drawText(text, rect.centerX(), textY, bubbleTextPaint)
        }

        val src = r.getSourceRect(currentAction, frameIndex)
        dstRect.set(0, topOffset, width, height)
        canvas.drawBitmap(r.rawBitmap(), src, dstRect, null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.rawX
                lastTouchY = event.rawY
                downRawX = event.rawX
                downRawY = event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - lastTouchX).toInt()
                val dy = (event.rawY - lastTouchY).toInt()
                if (abs(dx) > 1 || abs(dy) > 1) {
                    onMove(dx, dy)
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val moved = abs(event.rawX - downRawX) + abs(event.rawY - downRawY)
                if (moved < 18f) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapTime < 350L) {
                        onDoubleTap()
                    } else {
                        val greetings = listOf(
                            "Mrrp! ฅ^•ﻌ•^ฅ",
                            "Nyaa~ හෙලෝ! ✨",
                            "Purrr~ 💖",
                            "කොහොමද ඔයාට? 🐾",
                        )
                        triggerReaction(PetAction.JUMP, greetings[(tickCounter) % greetings.size])
                    }
                    lastTapTime = now
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun release() {
        renderer?.recycle()
        renderer = null
    }
}
