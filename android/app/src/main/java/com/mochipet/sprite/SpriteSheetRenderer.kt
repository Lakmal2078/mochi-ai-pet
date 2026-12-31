package com.mochipet.sprite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import com.mochipet.model.PetAction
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
         * Decodes only cell (0, 0) (idle frame 0) using BitmapRegionDecoder so gallery lists
         * can render all 9+ pets with minimal RAM (<200 KB per pet instead of ~14 MB).
         */
        fun loadPreviewThumbnail(context: Context, petId: String): Bitmap? {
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
