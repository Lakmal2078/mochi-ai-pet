package com.mochipet

import com.mochipet.ai.LocalPersonality
import com.mochipet.data.PetStore
import com.mochipet.model.ActivityTrigger
import com.mochipet.model.PetAction
import com.mochipet.model.PetPackManifest
import com.mochipet.overlay.ActivityMapper
import com.mochipet.overlay.AppCategory
import com.mochipet.overlay.OverlayBoundsMath
import com.mochipet.overlay.ReactionCooldownGate
import com.mochipet.overlay.ShakeDetector
import com.mochipet.overlay.TapComboDetector
import com.mochipet.sprite.SpriteSheetMath
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MochiUnitTest {

    @Test
    fun spriteSheetCellBoundsMatchV3Spec() {
        val first = SpriteSheetMath.cellBounds(0, 0)
        assertArrayEquals(intArrayOf(0, 0, 192, 208), first)

        val waveCol2 = SpriteSheetMath.cellBounds(PetAction.WAVE.row, 2)
        assertArrayEquals(intArrayOf(384, 624, 576, 832), waveCol2)
    }

    @Test
    fun lookDirectionMapsAllCardinalAndDiagonalSectors() {
        // East (0 deg) -> row 9, col 0
        assertEquals(Pair(9, 0), SpriteSheetMath.lookCellForDelta(10f, 0f))
        // South-East (45 deg) -> row 9, col 2
        assertEquals(Pair(9, 2), SpriteSheetMath.lookCellForDelta(10f, 10f))
        // South (90 deg) -> row 9, col 4
        assertEquals(Pair(9, 4), SpriteSheetMath.lookCellForDelta(0f, 10f))
        // West (180 deg) -> row 10, col 0
        assertEquals(Pair(10, 0), SpriteSheetMath.lookCellForDelta(-10f, 0f))
        // North (270 deg) -> row 10, col 4
        assertEquals(Pair(10, 4), SpriteSheetMath.lookCellForDelta(0f, -10f))
    }

    @Test
    fun moodMapsToExpectedAction() {
        assertEquals(PetAction.WAVE, SpriteSheetMath.actionForMood("happy"))
        assertEquals(PetAction.READY, SpriteSheetMath.actionForMood("excited"))
        assertEquals(PetAction.RUNNING, SpriteSheetMath.actionForMood("working"))
        assertEquals(PetAction.BLOCKED, SpriteSheetMath.actionForMood("dizzy"))
        assertEquals(PetAction.NEEDS_INPUT, SpriteSheetMath.actionForMood("needs_input"))
        assertEquals(PetAction.JUMP, SpriteSheetMath.actionForMood("playful"))
    }

    @Test
    fun localPersonalityRespondsInSinhalaAndAdaptsToSpecies() {
        val hi = LocalPersonality.reply("ආයුබෝවන් මෝචි", "Mochi")
        assertEquals("happy", hi.mood)
        assertTrue(hi.text.contains("Mochi"))

        val work = LocalPersonality.reply("මම කෝඩ් කරනවා", "Mochi")
        assertEquals("working", work.mood)

        val dogPack = PetPackManifest(id = "shiba-dog", displayName = "Shiba Dog", shortName = "Shiba", species = "dog")
        val dogHi = LocalPersonality.reply("hello", "Shiba", dogPack)
        assertTrue(dogHi.text.contains("Woof!"))

        val dragonPack = PetPackManifest(id = "pixel-dragon", displayName = "Pixel Dragon", shortName = "Dragon", species = "dragon")
        val dragonHi = LocalPersonality.reply("hi", "Dragon", dragonPack)
        assertTrue(dragonHi.text.contains("Rawr!"))

        val botPack = PetPackManifest(id = "astro-bot", displayName = "Astro Bot", shortName = "Astro", species = "robot")
        val botHi = LocalPersonality.reply("hi", "Astro", botPack)
        assertTrue(botHi.text.contains("Beep-boop!"))
    }

    @Test
    fun overlayBoundsClampingKeepsPetOnScreen() {
        assertEquals(Pair(0, 0), OverlayBoundsMath.clampPosition(-50, -20, 300, 400, 1080, 2400))
        assertEquals(Pair(780, 2000), OverlayBoundsMath.clampPosition(999, 2500, 300, 400, 1080, 2400))
        assertEquals(Pair(200, 500), OverlayBoundsMath.clampPosition(200, 500, 300, 400, 1080, 2400))
    }

    @Test
    fun appPackageClassifierCategorizesUserActivities() {
        assertEquals(AppCategory.CODING, ActivityMapper.classifyPackage("com.termux"))
        assertEquals(AppCategory.CODING, ActivityMapper.classifyPackage("com.github.android"))
        assertEquals(AppCategory.MEDIA, ActivityMapper.classifyPackage("com.google.android.youtube"))
        assertEquals(AppCategory.MEDIA, ActivityMapper.classifyPackage("com.spotify.music"))
        assertEquals(AppCategory.MESSAGING, ActivityMapper.classifyPackage("com.whatsapp"))
        assertEquals(AppCategory.MESSAGING, ActivityMapper.classifyPackage("org.telegram.messenger"))
        assertEquals(AppCategory.GAMING, ActivityMapper.classifyPackage("com.mojang.minecraftpe"))
        assertEquals(AppCategory.GAMING, ActivityMapper.classifyPackage("com.example.custom", isGameCategory = true))
        assertEquals(AppCategory.OTHER, ActivityMapper.classifyPackage("com.mochipet"))
        assertEquals(AppCategory.OTHER, ActivityMapper.classifyPackage("com.android.systemui"))
    }

    @Test
    fun activityMapperMapsTriggersToAnimationsAndStats() {
        val pack = PetPackManifest(id = "cyber-fox", displayName = "Cyber Fox", shortName = "CyberFox", species = "fox")
        val charging = ActivityMapper.reactionFor(ActivityTrigger.CHARGING, pack)
        assertEquals(PetAction.READY, charging.action)
        assertTrue(charging.energyDelta > 0)

        val dizzy = ActivityMapper.reactionFor(ActivityTrigger.SHAKE_DIZZY, pack)
        assertEquals(PetAction.BLOCKED, dizzy.action)
        assertEquals("dizzy", dizzy.mood)

        val coding = ActivityMapper.reactionFor(ActivityTrigger.APP_CODING, pack)
        assertEquals(PetAction.RUNNING, coding.action)

        val morning = ActivityMapper.reactionFor(ActivityTrigger.SCREEN_UNLOCK, pack, hourOfDay = 8)
        assertEquals(PetAction.WAVE, morning.action)
        assertTrue(morning.bubble.contains("සුබ උදෑසනක්"))

        val feed = ActivityMapper.reactionFor(ActivityTrigger.FEED, pack)
        assertTrue(feed.energyDelta > 0 && feed.affectionDelta > 0)
    }

    @Test
    fun shakeDetectorAndTapComboAndCooldownWorkAccurately() {
        val shake = ShakeDetector(minStepPx = 10f, windowMs = 600L, reversalsThreshold = 3)
        // Smooth one-direction drag does not trigger dizzy
        assertFalse(shake.recordDelta(20f, 100L))
        assertFalse(shake.recordDelta(25f, 150L))
        assertFalse(shake.recordDelta(18f, 200L))
        // Rapid reversals trigger dizzy on 3rd reversal
        assertFalse(shake.recordDelta(-22f, 250L))
        assertFalse(shake.recordDelta(24f, 320L))
        assertTrue(shake.recordDelta(-26f, 400L))

        val combo = TapComboDetector(windowMs = 1500L, comboThreshold = 3)
        assertFalse(combo.recordTap(1000L))
        assertFalse(combo.recordTap(1300L))
        assertTrue(combo.recordTap(1600L))

        val gate = ReactionCooldownGate()
        assertTrue(gate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 10_000L, 1_000L))
        assertFalse(gate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 10_000L, 5_000L))
        assertTrue(gate.shouldFire(ActivityTrigger.MUSIC_PLAYING, 10_000L, 12_000L))
    }

    @Test
    fun allNineSharedPetManifestsParseCleanly() {
        val sharedPetsDir = File("../shared/pets")
        if (!sharedPetsDir.exists()) return
        val expectedIds = setOf(
            "mochi-cat",
            "shiba-dog",
            "cyber-fox",
            "pixel-dragon",
            "astro-bot",
            "byte-ghost",
            "shadow-cat",
            "android-bugdroid",
            "flutter-dash",
        )
        val parsed = mutableSetOf<String>()
        sharedPetsDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val manifestFile = File(dir, "pet.json")
            val sheetFile = File(dir, "spritesheet.png")
            assertTrue("Missing pet.json in ${dir.name}", manifestFile.exists())
            assertTrue("Missing spritesheet.png in ${dir.name}", sheetFile.exists())
            val m = PetStore.parseManifest(JSONObject(manifestFile.readText()), dir.name, isBuiltIn = true)
            assertTrue(m.displayName.isNotBlank())
            assertTrue(m.shortName.isNotBlank())
            assertTrue(m.personality.tap.isNotEmpty())
            assertTrue(m.personality.coding.isNotEmpty())
            parsed.add(m.id)
        }
        assertEquals(expectedIds, parsed)
    }
}
