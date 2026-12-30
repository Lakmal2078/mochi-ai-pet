package com.mochipet.sprite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import com.mochipet.model.PetAction
import java.io.File

/**
 * Decodes and slices Antigravity Pet v3 8x11 spritesheets (1536x2288, 192x208 per cell).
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

    fun actionForMood(mood: String): PetAction = when (mood.lowercase()) {
        "happy" -> PetAction.WAVE
        "excited" -> PetAction.READY
        "working" -> PetAction.RUNNING
        "dizzy", "blocked" -> PetAction.BLOCKED
        "sleepy" -> PetAction.IDLE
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

    fun getFrameBitmap(action: PetAction, frameIndex: Int): Bitmap {
        val rect = getSourceRect(action, frameIndex)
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
    }
}
