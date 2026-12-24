package com.opensource.svgaplayer.compose.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.opensource.svgaplayer.compose.drawer.SVGAComposeDrawer
import com.opensource.svgaplayer.compose.dynamic.SVGADynamicState
import com.opensource.svgaplayer.compose.entities.SVGAVideoSpriteEntity
import com.opensource.svgaplayer.compose.entities.SVGAVideoSpriteFrameEntity
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.state.SVGAPlayerState
import com.opensource.svgaplayer.compose.state.rememberSVGAPlayerState
import com.opensource.svgaplayer.compose.utils.SVGARect
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun SVGAPlayer(
    composition: SVGAComposition?,
    modifier: Modifier = Modifier,
    state: SVGAPlayerState = rememberSVGAPlayerState(),
    dynamicState: SVGADynamicState? = null,
    contentScale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.Center,
    antiAlias: Boolean = true,
    muted: Boolean = false,
    volume: Float = 1f,
    clearsAfterDetached: Boolean = false,
    onClickArea: ((key: String) -> Unit)? = null,
    onStep: ((frame: Int, percentage: Double) -> Unit)? = null,
    onRepeat: (() -> Unit)? = null,
    onFinished: (() -> Unit)? = null,
    onPause: (() -> Unit)? = null,
) {
    val drawer = remember(composition) {
        composition?.let { SVGAComposeDrawer(it) }
    }
    val textMeasurer = rememberTextMeasurer()

    val latestOnClickArea = rememberUpdatedState(onClickArea)
    val latestOnStep = rememberUpdatedState(onStep)
    val latestOnRepeat = rememberUpdatedState(onRepeat)
    val latestOnFinished = rememberUpdatedState(onFinished)
    val latestOnPause = rememberUpdatedState(onPause)

    LaunchedEffect(composition, state, state.isPlaying, state.playTrigger) {
        state.bindComposition(composition)
        if (composition != null) {
            state.runAnimationLoop(
                composition = composition,
                onStep = latestOnStep.value,
                onRepeat = latestOnRepeat.value,
                onFinished = latestOnFinished.value,
                onPause = latestOnPause.value,
            )
        }
    }

    LaunchedEffect(composition, muted, volume) {
        composition?.setAudioVolume(if (muted) 0f else volume)
    }

    DisposableEffect(composition, clearsAfterDetached) {
        onDispose {
            drawer?.clearTextCache()
            composition?.stopAudio()
            if (clearsAfterDetached) {
                composition?.clear()
            }
        }
    }

    val pointerModifier = if ((onClickArea != null) && (drawer != null)) {
        Modifier.pointerInput(drawer) {
            detectTapGestures { offset ->
                drawer.findHitClickArea(offset.x, offset.y)?.let { key ->
                    latestOnClickArea.value?.invoke(key)
                }
            }
        }
    } else {
        Modifier
    }

    Spacer(
        modifier = modifier
            .then(pointerModifier)
            .drawWithCache {
                var lastAudioFrame = -1
                onDrawBehind {
                    val activeDrawer = drawer ?: return@onDrawBehind
                    if (state.isClearedState.value) return@onDrawBehind
                    val frameIndex = state.currentFrameState.intValue
                    // Read dynamic version strictly in Draw phase to invalidate without recomposing.
                    dynamicState?.versionState?.intValue
                    val shouldTriggerAudio = state.isPlaying && (frameIndex != lastAudioFrame)
                    if (state.isPlaying) {
                        lastAudioFrame = frameIndex
                    } else {
                        lastAudioFrame = -1
                    }
                    activeDrawer.drawFrame(
                        drawScope = this,
                        frameIndex = frameIndex,
                        dynamicState = dynamicState,
                        contentScale = contentScale,
                        alignment = alignment,
                        antiAlias = antiAlias,
                        textMeasurer = textMeasurer,
                        playAudioEnabled = shouldTriggerAudio,
                    )
                }
            },
    )
}

@Preview(name = "SVGA Player Vector Preview")
@Composable
private fun SVGAPlayerVectorPreview() {
    val previewComposition = remember {
        val shapeJson = JSONObject().apply {
            put("type", "rect")
            put(
                "args",
                JSONObject().apply {
                    put("x", 20.0)
                    put("y", 20.0)
                    put("width", 160.0)
                    put("height", 160.0)
                    put("cornerRadius", 36.0)
                },
            )
            put(
                "styles",
                JSONObject().apply {
                    put("fill", JSONArray(listOf(0.16, 0.45, 0.96, 1.0)))
                },
            )
        }
        val circleJson = JSONObject().apply {
            put("type", "ellipse")
            put(
                "args",
                JSONObject().apply {
                    put("x", 100.0)
                    put("y", 100.0)
                    put("radiusX", 48.0)
                    put("radiusY", 48.0)
                },
            )
            put(
                "styles",
                JSONObject().apply {
                    put("fill", JSONArray(listOf(1.0, 1.0, 1.0, 0.95)))
                },
            )
        }
        val triangleJson = JSONObject().apply {
            put("type", "shape")
            put("args", JSONObject().apply { put("d", "M 86 76 L 128 100 L 86 124 Z") })
            put(
                "styles",
                JSONObject().apply {
                    put("fill", JSONArray(listOf(0.16, 0.45, 0.96, 1.0)))
                },
            )
        }
        val frameJson = JSONObject().apply {
            put("alpha", 1.0)
            put(
                "layout",
                JSONObject().apply {
                    put("x", 0.0)
                    put("y", 0.0)
                    put("width", 200.0)
                    put("height", 200.0)
                },
            )
            put("shapes", JSONArray().apply {
                put(shapeJson)
                put(circleJson)
                put(triangleJson)
            })
        }
        val sprite = SVGAVideoSpriteEntity(
            imageKey = "badge",
            matteKey = null,
            frames = listOf(SVGAVideoSpriteFrameEntity(frameJson)),
        )
        SVGAComposition(
            videoSize = SVGARect(0.0, 0.0, 200.0, 200.0),
            fps = 20,
            frames = 1,
            spriteList = listOf(sprite),
        )
    }
    val previewState = rememberSVGAPlayerState(autoPlay = false)
    SVGAPlayer(
        composition = previewComposition,
        state = previewState,
        modifier = Modifier.size(160.dp),
    )
}
