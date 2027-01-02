package com.mochipet

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mochipet.data.PetStore
import com.mochipet.model.AnimationMode
import com.mochipet.model.ExtendedAnimState
import com.mochipet.overlay.ActivityMapper
import com.mochipet.overlay.ActivitySource
import com.mochipet.overlay.AgentEventBridgeReducer
import com.mochipet.overlay.NormalizedAgentEvent
import com.mochipet.overlay.PetStateMachine
import com.mochipet.overlay.PetStateMachineConfig
import com.mochipet.sprite.ExtendedSpriteRenderer
import com.mochipet.sprite.SpriteSheetRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/**
 * Physical-device / Android instrumentation test suite verifying real APK asset decoding,
 * all 264 CodePuff extended animations on Android Canvas/Bitmap, settings persistence,
 * and local-only privacy invariants.
 */
@RunWith(AndroidJUnit4::class)
class CodePuffDeviceTest {

    private val codePuffIds = listOf(
        "codepuff-classic",
        "codepuff-alpha",
        "codepuff-fox",
        "codepuff-bot",
        "codepuff-slime",
        "codepuff-mage",
        "codepuff-penny",
        "codepuff-orange",
    )

    @Test
    fun deviceDiscoversAll17BundledPacksAndDecodesThumbnails() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = PetStore(context)
        val packs = store.listPetPacks()

        assertEquals("Expected 17 bundled companion packs in APK assets", 17, packs.size)
        assertEquals("mochi-cat must remain default first pack", "mochi-cat", packs.first().id)

        val byId = packs.associateBy { it.id }
        for (id in codePuffIds) {
            val pack = byId[id]
            assertNotNull("Missing bundled CodePuff pack $id", pack)
            assertTrue("Expected extended states for $id", pack!!.supportsExtendedStates)
            assertEquals(33, pack.extendedAnimations?.states?.size)
        }

        // Decode every thumbnail via real Android BitmapFactory / BitmapRegionDecoder
        for (pack in packs) {
            val thumb = SpriteSheetRenderer.loadPreviewThumbnail(context, pack.id)
            assertNotNull("Thumbnail decode failed on device for ${pack.id}", thumb)
            assertTrue(thumb!!.width > 0 && thumb.height > 0)
            thumb.recycle()
        }
    }

    @Test
    fun all264ExtendedAnimationsRenderDistinctFramesWithTransparentBackgroundOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = PetStore(context)
        val packs = store.listPetPacks().associateBy { it.id }

        var verifiedCount = 0
        for (id in codePuffIds) {
            val pack = packs[id]!!
            val renderer = ExtendedSpriteRenderer.loadForPack(context, pack)
            try {
                for (state in ExtendedAnimState.entries) {
                    assertTrue("Renderer missing $state for $id", renderer.supportsState(state))
                    val stManifest = pack.extendedAnimations!!.states[state.wireKey]!!
                    val firstFrameDur = stManifest.frames.first().durationMs.toLong()

                    val bmp0 = renderer.getFrameBitmap(state, elapsedMs = 0L, fallbackFrameIndex = 0, reducedMotion = false)
                    assertNotNull("Frame 0 decode failed for $id/${state.wireKey}", bmp0)
                    assertEquals("Top-left pixel must be transparent for $id/${state.wireKey}", 0, Color.alpha(bmp0!!.getPixel(0, 0)))

                    // Find the first distinct frame index in the timeline to verify live animation movement
                    val secondStep = stManifest.frames.firstOrNull { it.index != stManifest.frames.first().index }
                    assertNotNull("Expected >=2 distinct frame indices in $id/${state.wireKey}", secondStep)
                    val elapsedSecond = stManifest.frames
                        .takeWhile { it.index == stManifest.frames.first().index }
                        .sumOf { it.durationMs.toLong() }
                        .coerceAtLeast(firstFrameDur)

                    val bmp1 = renderer.getFrameBitmap(state, elapsedMs = elapsedSecond, fallbackFrameIndex = 1, reducedMotion = false)
                    assertNotNull("Second frame decode failed for $id/${state.wireKey}", bmp1)

                    assertNotEquals(
                        "Frames 0 and next distinct step must differ visually for $id/${state.wireKey}",
                        bitmapDigest(bmp0),
                        bitmapDigest(bmp1!!),
                    )
                    bmp0.recycle()
                    bmp1.recycle()
                    verifiedCount++
                }
            } finally {
                renderer.recycle()
            }
        }
        assertEquals(264, verifiedCount)
    }

    @Test
    fun deviceSettingsRoundTripAndAgentEventsWorkHonestyFirst() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = PetStore(context)
        val original = store.loadSettings()
        try {
            val updated = original.copy(
                aiAgentReactions = true,
                breakReminderEnabled = true,
                breakReminderMinutes = 45,
                animationMode = AnimationMode.REDUCED,
                idleBoredMinutes = 4,
                idleCoffeeMinutes = 9,
                idleSleepingMinutes = 14,
            )
            store.saveSettings(updated)
            val reloaded = store.loadSettings()
            assertTrue(reloaded.aiAgentReactions)
            assertTrue(reloaded.breakReminderEnabled)
            assertEquals(45, reloaded.breakReminderMinutes)
            assertEquals(AnimationMode.REDUCED, reloaded.animationMode)
            assertEquals(4, reloaded.idleBoredMinutes)
            assertEquals(9, reloaded.idleCoffeeMinutes)
            assertEquals(14, reloaded.idleSleepingMinutes)
            assertTrue(reloaded.privacyLocalOnlyActivity)
        } finally {
            store.saveSettings(original)
        }

        // Verify authentic agent events on device runtime
        val sm = PetStateMachine(
            PetStateMachineConfig(smartActivityEnabled = true, aiAgentReactionsEnabled = true, defaultDebounceMs = 0L),
            initialNowMs = 0L,
        )
        val reducer = AgentEventBridgeReducer()
        val evStart = NormalizedAgentEvent.parseJson("""{"agent":"antigravity","session_id":"dev1","event_type":"tool_start","activity":"test"}""")!!
        val evPass = NormalizedAgentEvent.parseJson("""{"agent":"antigravity","session_id":"dev1","event_type":"tool_end","activity":"test","outcome":"success","test_verdict":"pass"}""")!!
        sm.pushEvent(reducer.toActivityEvent(evStart, 1000L)!!, 1000L)
        assertEquals(ExtendedAnimState.TESTING, sm.evaluate(1000L).state)
        sm.pushEvent(reducer.toActivityEvent(evPass, 2000L)!!, 2000L)
        assertEquals(ExtendedAnimState.SUCCESS, sm.evaluate(2000L).state)
        assertEquals(ActivitySource.AGENT, sm.evaluate(2000L).source)
        assertFalse(ActivityMapper.isLocalOnlyActivityTrigger(com.mochipet.model.ActivityTrigger.PETTING))
        assertTrue(ActivityMapper.isLocalOnlyActivityTrigger(com.mochipet.model.ActivityTrigger.APP_CODING))
    }

    private fun bitmapDigest(bmp: android.graphics.Bitmap): String {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(pixels.size * 4)
        for (i in pixels.indices) {
            val p = pixels[i]
            buf[i * 4] = (p ushr 24).toByte()
            buf[i * 4 + 1] = (p ushr 16).toByte()
            buf[i * 4 + 2] = (p ushr 8).toByte()
            buf[i * 4 + 3] = p.toByte()
        }
        return md.digest(buf).joinToString("") { "%02x".format(it) }
    }
}
