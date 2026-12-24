package com.opensource.svgaplayer.compose

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.opensource.svgaplayer.compose.dynamic.SVGADynamicState
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.state.SVGAPlayerState
import com.opensource.svgaplayer.compose.ui.SVGAPlayer
import com.opensource.svgaplayer.compose.utils.SVGAFillMode
import com.opensource.svgaplayer.compose.utils.SVGARange
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SVGAComposePlayerUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createSimpleComposition(frames: Int = 20, fps: Int = 60): SVGAComposition {
        val framesJson = JSONArray().apply {
            repeat(frames) {
                put(JSONObject().apply {
                    put("alpha", 1.0)
                    put("layout", JSONObject().apply {
                        put("x", 0.0)
                        put("y", 0.0)
                        put("width", 100.0)
                        put("height", 100.0)
                    })
                })
            }
        }
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", fps)
                put("frames", frames)
            })
            put("images", JSONObject())
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "btn")
                    put("matteKey", "")
                    put("frames", framesJson)
                })
            })
        }
        return SVGAComposition(json, File("/tmp")).apply {
            imageMap["btn"] = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.GREEN)
            }
        }
    }

    @Test
    fun player_zeroRecompositionAcrossAnimatedFrames() {
        composeTestRule.mainClock.autoAdvance = false
        val composition = createSimpleComposition(frames = 60, fps = 60)
        val state = SVGAPlayerState(autoPlay = true, iterations = 1)
        val recompositions = AtomicInteger(0)

        composeTestRule.setContent {
            SideEffect {
                recompositions.incrementAndGet()
            }
            SVGAPlayer(
                composition = composition,
                state = state,
                modifier = Modifier.size(100.dp),
            )
        }

        composeTestRule.waitForIdle()
        val baseline = recompositions.get()

        // Advance 45 frames (~750ms) and assert the hosting composable never recomposed
        repeat(45) {
            composeTestRule.mainClock.advanceTimeByFrame()
        }
        assertTrue("Expected frame index to advance", state.currentFrame > 0)
        assertEquals("SVGA playback must not trigger per-frame recomposition", baseline, recompositions.get())
    }

    @Test
    fun player_supportsStepRangeReverseAndFillModes() {
        composeTestRule.mainClock.autoAdvance = false
        val composition = createSimpleComposition(frames = 10, fps = 10)
        val state = SVGAPlayerState(autoPlay = false, iterations = 1, fillMode = SVGAFillMode.Backward)
        var finishedCount = 0

        composeTestRule.setContent {
            SVGAPlayer(
                composition = composition,
                state = state,
                modifier = Modifier.size(100.dp),
                onFinished = { finishedCount++ },
            )
        }

        composeTestRule.runOnIdle {
            state.stepToFrame(4, andPlay = false)
            assertEquals(4, state.currentFrame)
            state.stepToPercentage(0.9f, andPlay = false)
            assertEquals(9, state.currentFrame)
            state.play(range = SVGARange(2, 3), reverse = true)
        }

        repeat(40) {
            composeTestRule.mainClock.advanceTimeByFrame()
        }
        composeTestRule.runOnIdle {
            assertFalse(state.isPlaying)
            assertEquals(1, finishedCount)
            assertEquals(2, state.currentFrame)
        }
    }

    @Test
    fun player_onClickAreaDispatchesKeyOnTap() {
        val composition = createSimpleComposition(frames = 1, fps = 10)
        val dynamic = SVGADynamicState().apply { setClickArea("btn") }
        val state = SVGAPlayerState(autoPlay = false)
        var clickedKey: String? = null

        composeTestRule.setContent {
            SVGAPlayer(
                composition = composition,
                state = state,
                dynamicState = dynamic,
                modifier = Modifier
                    .size(120.dp)
                    .testTag("svga_player"),
                onClickArea = { key -> clickedKey = key },
            )
        }

        composeTestRule.onNodeWithTag("svga_player").performTouchInput { click() }
        composeTestRule.runOnIdle {
            assertEquals("btn", clickedKey)
        }
    }

    @Test
    fun player_clearsCompositionOnDisposeWhenConfigured() {
        val composition = createSimpleComposition(frames = 5, fps = 10)
        val state = SVGAPlayerState(autoPlay = false)
        var showPlayer by mutableStateOf(true)

        composeTestRule.setContent {
            if (showPlayer) {
                SVGAPlayer(
                    composition = composition,
                    state = state,
                    clearsAfterDetached = true,
                    modifier = Modifier.size(80.dp),
                )
            }
        }

        composeTestRule.runOnIdle {
            assertTrue(composition.spriteList.isNotEmpty())
            showPlayer = false
        }
        composeTestRule.waitForIdle()
        assertTrue(composition.spriteList.isEmpty())
    }
}
