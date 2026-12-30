package com.mochipet

import com.mochipet.ai.LocalPersonality
import com.mochipet.model.PetAction
import com.mochipet.overlay.OverlayBoundsMath
import com.mochipet.sprite.SpriteSheetMath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MochiUnitTest {

    @Test
    fun spriteSheetCellBoundsMatchV3Spec() {
        val first = SpriteSheetMath.cellBounds(0, 0)
        assertArrayEquals(intArrayOf(0, 0, 192, 208), first)

        val waveCol2 = SpriteSheetMath.cellBounds(PetAction.WAVE.row, 2)
        assertArrayEquals(intArrayOf(384, 624, 576, 832), waveCol2)
    }

    @Test
    fun moodMapsToExpectedAction() {
        assertEquals(PetAction.WAVE, SpriteSheetMath.actionForMood("happy"))
        assertEquals(PetAction.READY, SpriteSheetMath.actionForMood("excited"))
        assertEquals(PetAction.RUNNING, SpriteSheetMath.actionForMood("working"))
        assertEquals(PetAction.BLOCKED, SpriteSheetMath.actionForMood("dizzy"))
    }

    @Test
    fun localPersonalityRespondsInSinhala() {
        val hi = LocalPersonality.reply("ආයුබෝවන් මෝචි", "Mochi")
        assertEquals("happy", hi.mood)
        assertTrue(hi.text.contains("Mochi"))

        val work = LocalPersonality.reply("මම කෝඩ් කරනවා", "Mochi")
        assertEquals("working", work.mood)
    }

    @Test
    fun overlayBoundsClampingKeepsPetOnScreen() {
        assertEquals(Pair(0, 0), OverlayBoundsMath.clampPosition(-50, -20, 300, 400, 1080, 2400))
        assertEquals(Pair(780, 2000), OverlayBoundsMath.clampPosition(999, 2500, 300, 400, 1080, 2400))
        assertEquals(Pair(200, 500), OverlayBoundsMath.clampPosition(200, 500, 300, 400, 1080, 2400))
    }
}
