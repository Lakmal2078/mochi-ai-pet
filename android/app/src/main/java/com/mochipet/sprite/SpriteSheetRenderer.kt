package com.mochipet.sprite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import com.mochipet.model.ExtendedAnimState
import com.mochipet.model.ExtendedAnimationsManifest
import com.mochipet.model.PetAction
import com.mochipet.model.PetPackManifest
import java.io.File
import kotlin.math.atan2

/**
 * Decodes and slices Antigravity Pet v3 8x11 spritesheets (1536x2288, 192x208 per cell),
 * including 16-direction eye/head tracking across rows 9 and 10.
 */
object SpriteSheetMath {
    const val COLS = 8
    const val ROWS = 11
    const val CELL_W = 192
    const val CELL_H = 208
    const val EXPECTED_W = COLS * CELL_W
    const val EXPECTED_H = ROWS * CELL_H

    fun cellBounds(row: Int, col: Int, sheetWidth: Int = EXPECTED_W, sheetHeight: Int = EXPECTED_H): IntArray {
        val cw = sheetWidth / COLS
        val ch = sheetHeight / ROWS
        val safeRow = row.coerceIn(0, ROWS - 1)
        val safeCol = col.coerceIn(0, COLS - 1)
        return intArrayOf(safeCol * cw, safeRow * ch, (safeCol + 1) * cw, (safeRow + 1) * ch)
    }

    /**
     * Maps a (dx, dy) vector to one of the 16 look-direction cells (rows 9..10, cols 0..7),
     * starting at East (0 degrees: +x, 0) and moving clockwise in 22.5-degree sectors.
     */
    fun lookCellForDelta(dx: Float, dy: Float): Pair<Int, Int> {
        if (dx == 0f && dy == 0f) return Pair(9, 0)
        val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        val normalized = ((angleDeg % 360.0) + 360.0) % 360.0
        val sector = (((normalized + 11.25) / 22.5).toInt()) % 16
        return if (sector < 8) Pair(9, sector) else Pair(10, sector - 8)
    }

    fun actionForMood(mood: String): PetAction = when (mood.lowercase()) {
        "happy", "love" -> PetAction.WAVE
        "excited", "celebrate", "proud" -> PetAction.READY
        "working", "coding" -> PetAction.RUNNING
        "dizzy", "blocked", "error", "angry" -> PetAction.BLOCKED
        "needs_input", "curious", "waiting", "sad" -> PetAction.NEEDS_INPUT
        "playful", "jump" -> PetAction.JUMP
        "sleepy", "calm" -> PetAction.IDLE
        else -> PetAction.IDLE
    }
}

data class ExtendedDrawFrame(
    val bitmap: Bitmap,
    val sourceRect: Rect,
    val isPixelArt: Boolean,
)

/**
 * Lazy-cached extended animation strip renderer supporting all 33 CodePuff states with
 * per-frame timing, bounded RAM footprint (LRU max 8 strips), and seamless v3 fallback.
 */
class ExtendedSpriteRenderer(
    private val context: Context,
    val pack: PetPackManifest,
    private val v3Renderer: SpriteSheetRenderer?,
) {
    private val stripCache = LinkedHashMap<String, Bitmap>(8, 0.75f, true)
    private val maxCachedStrips = 8

    fun supportsState(state: ExtendedAnimState): Boolean {
        return pack.extendedAnimations?.hasState(state.wireKey) == true
    }

    fun getFrame(
        state: ExtendedAnimState,
        elapsedMs: Long,
        fallbackFrameIndex: Int,
        reducedMotion: Boolean = false,
    ): ExtendedDrawFrame? {
        val ext = pack.extendedAnimations
        if (ext != null && ext.hasState(state.wireKey)) {
            val resolved = ext.frameAt(state.wireKey, elapsedMs, reducedMotion)
            if (resolved != null) {
                val (stateManifest, stripIndex) = resolved
                val stripBmp = loadStripBitmap(stateManifest.sheet)
                if (stripBmp != null && !stripBmp.isRecycled) {
                    val left = (stripIndex * ext.cellWidth).coerceIn(0, (stripBmp.width - ext.cellWidth).coerceAtLeast(0))
                    val src = Rect(left, 0, (left + ext.cellWidth).coerceAtMost(stripBmp.width), ext.cellHeight.coerceAtMost(stripBmp.height))
                    return ExtendedDrawFrame(stripBmp, src, isPixelArt = true)
                }
            }
        }
        val v3 = v3Renderer ?: return null
        val src = v3.getSourceRect(state.v3Fallback, if (reducedMotion) 0 else fallbackFrameIndex)
        return ExtendedDrawFrame(v3.rawBitmap(), src, isPixelArt = pack.isPixelArt)
    }

    fun getFrameBitmap(
        state: ExtendedAnimState,
        elapsedMs: Long,
        fallbackFrameIndex: Int,
        reducedMotion: Boolean = false,
    ): Bitmap? {
        val drawFrame = getFrame(state, elapsedMs, fallbackFrameIndex, reducedMotion) ?: return null
        val r = drawFrame.sourceRect
        if (r.width() <= 0 || r.height() <= 0) return null
        return runCatching {
            Bitmap.createBitmap(drawFrame.bitmap, r.left, r.top, r.width(), r.height())
        }.getOrNull()
    }

    fun getV3ActionFrame(action: PetAction, frameIndex: Int): ExtendedDrawFrame? {
        val v3 = v3Renderer ?: return null
        return ExtendedDrawFrame(v3.rawBitmap(), v3.getSourceRect(action, frameIndex), isPixelArt = pack.isPixelArt)
    }

    fun getLookFrame(dx: Float, dy: Float): ExtendedDrawFrame? {
        val v3 = v3Renderer ?: return null
        return ExtendedDrawFrame(v3.rawBitmap(), v3.getLookSourceRect(dx, dy), isPixelArt = pack.isPixelArt)
    }

    private fun loadStripBitmap(relSheet: String): Bitmap? {
        stripCache[relSheet]?.let { cached ->
            if (!cached.isRecycled) return cached
            stripCache.remove(relSheet)
        }
        val customFile = File(context.filesDir, "pets/${pack.id}/$relSheet")
        val bmp = if (customFile.exists()) {
            BitmapFactory.decodeFile(customFile.absolutePath)
        } else {
            runCatching {
                context.assets.open("pets/${pack.id}/$relSheet").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
        }
        if (bmp != null) {
            stripCache[relSheet] = bmp
            while (stripCache.size > maxCachedStrips) {
                val eldestKey = stripCache.keys.firstOrNull() ?: break
                val evicted = stripCache.remove(eldestKey)
                if (evicted != null && !evicted.isRecycled) evicted.recycle()
            }
        }
        return bmp
    }

    fun recycle() {
        stripCache.values.forEach { if (!it.isRecycled) it.recycle() }
        stripCache.clear()
        v3Renderer?.recycle()
    }

    companion object {
        fun loadForPack(context: Context, pack: PetPackManifest): ExtendedSpriteRenderer {
            val v3 = SpriteSheetRenderer.loadForPet(context, pack.id)
            return ExtendedSpriteRenderer(context, pack, v3)
        }
    }
}

class SpriteSheetRenderer(private val bitmap: Bitmap) {
    val cellWidth: Int = bitmap.width / SpriteSheetMath.COLS
    val cellHeight: Int = bitmap.height / SpriteSheetMath.ROWS

    fun getSourceRect(action: PetAction, frameIndex: Int): Rect {
        val col = ((frameIndex % action.frameCount) + action.frameCount) % action.frameCount
        val b = SpriteSheetMath.cellBounds(action.row, col, bitmap.width, bitmap.height)
        return Rect(b[0], b[1], b[2], b[3])
    }

    fun getLookSourceRect(dx: Float, dy: Float): Rect {
        val (row, col) = SpriteSheetMath.lookCellForDelta(dx, dy)
        val b = SpriteSheetMath.cellBounds(row, col, bitmap.width, bitmap.height)
        return Rect(b[0], b[1], b[2], b[3])
    }

    fun getFrameBitmap(action: PetAction, frameIndex: Int): Bitmap {
        val rect = getSourceRect(action, frameIndex)
        return Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.width(), rect.height())
    }

    fun getLookFrameBitmap(dx: Float, dy: Float): Bitmap {
        val rect = getLookSourceRect(dx, dy)
        return Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.width(), rect.height())
    }

    fun rawBitmap(): Bitmap = bitmap

    fun recycle() {
        if (!bitmap.isRecycled) bitmap.recycle()
    }

    companion object {
        fun loadForPet(context: Context, petId: String): SpriteSheetRenderer? {
            val customFile = File(context.filesDir, "pets/$petId/spritesheet.png")
            val bmp = if (customFile.exists()) {
                BitmapFactory.decodeFile(customFile.absolutePath)
            } else {
                runCatching {
                    context.assets.open("pets/$petId/spritesheet.png").use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }.getOrNull() ?: runCatching {
                    context.assets.open("pets/mochi-cat/spritesheet.png").use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }.getOrNull()
            }
            return bmp?.let { SpriteSheetRenderer(it) }
        }

        /**
         * Prefers crisp dedicated thumbnail.png if present; otherwise decodes only cell (0, 0)
         * via BitmapRegionDecoder so gallery lists keep RAM usage minimal.
         */
        fun loadPreviewThumbnail(context: Context, petId: String): Bitmap? {
            val customThumb = File(context.filesDir, "pets/$petId/thumbnail.png")
            if (customThumb.exists()) {
                val decoded = runCatching { BitmapFactory.decodeFile(customThumb.absolutePath) }.getOrNull()
                if (decoded != null) return decoded
            }
            val assetThumb = runCatching {
                context.assets.open("pets/$petId/thumbnail.png").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
            if (assetThumb != null) return assetThumb

            val customFile = File(context.filesDir, "pets/$petId/spritesheet.png")
            return runCatching {
                val decoder = if (customFile.exists()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        BitmapRegionDecoder.newInstance(customFile.absolutePath)
                    } else {
                        @Suppress("DEPRECATION")
                        BitmapRegionDecoder.newInstance(customFile.absolutePath, false)
                    }
                } else {
                    context.assets.open("pets/$petId/spritesheet.png").use { stream ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            BitmapRegionDecoder.newInstance(stream)
                        } else {
                            @Suppress("DEPRECATION")
                            BitmapRegionDecoder.newInstance(stream, false)
                        }
                    }
                }
                if (decoder != null) {
                    try {
                        val cw = (decoder.width / SpriteSheetMath.COLS).coerceAtLeast(1)
                        val ch = (decoder.height / SpriteSheetMath.ROWS).coerceAtLeast(1)
                        decoder.decodeRegion(Rect(0, 0, cw, ch), BitmapFactory.Options())
                    } finally {
                        decoder.recycle()
                    }
                } else {
                    null
                }
            }.getOrNull()
        }
    }
}
