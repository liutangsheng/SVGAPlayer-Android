package com.opensource.svgaplayer.compose.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.utils.SVGAFillMode
import com.opensource.svgaplayer.compose.utils.SVGARange
import com.opensource.svgaplayer.compose.utils.SVGA_ITERATIONS_INFINITE
import kotlin.math.floor

@Stable
class SVGAPlayerState(
    val autoPlay: Boolean = true,
    val iterations: Int = SVGA_ITERATIONS_INFINITE,
    val fillMode: SVGAFillMode = SVGAFillMode.Forward,
    val clearsAfterStop: Boolean = false,
    val speed: Float = 1f,
    val ignoreSystemAnimatorScale: Boolean = true,
) {
    internal val currentFrameState = mutableIntStateOf(0)
    internal val isClearedState = mutableStateOf(false)
    internal var playTrigger: Int by mutableIntStateOf(0)
        private set

    var isPlaying: Boolean by mutableStateOf(autoPlay)
        internal set

    var iteration: Int by mutableIntStateOf(0)
        internal set

    private var boundTotalFrames: Int = 0
    private var activeRange: SVGARange? = null
    private var activeReverse: Boolean = false
    private var pendingStartFrame: Int? = null
    private var pauseCallbackRequested: Boolean = false

    val currentFrame: Int
        get() = currentFrameState.intValue

    val progress: Float
        get() {
            val total = boundTotalFrames
            if (total <= 0) return 0f
            return (currentFrameState.intValue + 1).toFloat() / total.toFloat()
        }

    internal fun bindComposition(composition: SVGAComposition?) {
        boundTotalFrames = composition?.frames ?: 0
        if ((composition != null) && autoPlay && !isPlaying && (pendingStartFrame == null) && !pauseCallbackRequested) {
            isClearedState.value = false
        }
    }

    fun play(range: SVGARange? = null, reverse: Boolean = false) {
        activeRange = range
        activeReverse = reverse
        isClearedState.value = false
        pauseCallbackRequested = false
        isPlaying = true
        playTrigger++
    }

    fun pause() {
        isPlaying = false
        pauseCallbackRequested = true
    }

    fun stop(clear: Boolean = clearsAfterStop) {
        isPlaying = false
        pendingStartFrame = null
        pauseCallbackRequested = false
        isClearedState.value = clear
    }

    fun restart() {
        pendingStartFrame = null
        iteration = 0
        play(activeRange, activeReverse)
    }

    fun stepToFrame(frame: Int, andPlay: Boolean = false) {
        val total = boundTotalFrames
        val clampedFrame = if (total > 0) frame.coerceIn(0, total - 1) else maxOf(0, frame)
        isClearedState.value = false
        currentFrameState.intValue = clampedFrame
        if (andPlay) {
            pendingStartFrame = clampedFrame
            play(activeRange, activeReverse)
        } else {
            pause()
        }
    }

    fun stepToPercentage(percentage: Float, andPlay: Boolean = false) {
        val total = boundTotalFrames
        if (total <= 0) return
        var frame = (total * percentage.coerceIn(0f, 1f)).toInt()
        if (frame >= total) {
            frame = total - 1
        }
        stepToFrame(frame, andPlay)
    }

    internal suspend fun runAnimationLoop(
        composition: SVGAComposition,
        onStep: ((frame: Int, percentage: Double) -> Unit)?,
        onRepeat: (() -> Unit)?,
        onFinished: (() -> Unit)?,
        onPause: (() -> Unit)?,
    ) {
        boundTotalFrames = composition.frames
        if (composition.frames <= 0) {
            isPlaying = false
            return
        }

        if (!isPlaying) {
            if (pauseCallbackRequested) {
                pauseCallbackRequested = false
                composition.pauseAudio()
                onPause?.invoke()
            } else {
                composition.stopAudio()
            }
            return
        }

        val range = activeRange
        val reverse = activeReverse
        val startFrame = maxOf(0, range?.location ?: 0)
        val rangeEnd = ((range?.location ?: 0).toLong() + (range?.length ?: Int.MAX_VALUE)) - 1L
        val endFrame = minOf(composition.frames - 1L, rangeEnd).toInt()
        if (endFrame < startFrame) {
            isPlaying = false
            return
        }

        val frameCount = endFrame - startFrame + 1
        val fps = composition.fps.coerceAtLeast(1)
        val baseDurationNanos = (frameCount * 1_000_000_000.0 / fps).coerceAtLeast(1.0)
        val speedFactor = if (speed <= 0f) 1f else speed
        val systemScale = if (ignoreSystemAnimatorScale) {
            1f
        } else {
            kotlin.coroutines.coroutineContext[MotionDurationScale]?.scaleFactor?.let { if (it <= 0f) 1f else it } ?: 1f
        }
        val effectiveRate = speedFactor / systemScale
        val isInfinite = iterations <= SVGA_ITERATIONS_INFINITE

        val initialFrame = pendingStartFrame?.coerceIn(startFrame, endFrame)
            ?: if (reverse) endFrame else startFrame
        pendingStartFrame = null

        val initialOffset = if (reverse) endFrame - initialFrame else initialFrame - startFrame
        var elapsedNanos = (initialOffset.toDouble() / frameCount.toDouble()) * baseDurationNanos
        var lastLoopIndex = 0
        var lastFrame = initialFrame
        iteration = 0
        isClearedState.value = false
        currentFrameState.intValue = initialFrame
        onStep?.invoke(initialFrame, (initialFrame + 1).toDouble() / composition.frames.toDouble())

        var lastFrameNanos = withFrameNanos { it }
        while (isPlaying) {
            val frameNanos = withFrameNanos { it }
            val deltaNanos = (frameNanos - lastFrameNanos).coerceAtLeast(0L)
            lastFrameNanos = frameNanos
            elapsedNanos += deltaNanos * effectiveRate

            val totalLoopsElapsed = floor(elapsedNanos / baseDurationNanos).toInt()
            if (!isInfinite && (totalLoopsElapsed >= iterations)) {
                isPlaying = false
                composition.stopAudio()
                when (fillMode) {
                    SVGAFillMode.Backward -> currentFrameState.intValue = startFrame
                    SVGAFillMode.Forward -> currentFrameState.intValue = endFrame
                    SVGAFillMode.Clear -> isClearedState.value = true
                }
                onFinished?.invoke()
                return
            }

            if (totalLoopsElapsed > lastLoopIndex) {
                lastLoopIndex = totalLoopsElapsed
                iteration = totalLoopsElapsed
                onRepeat?.invoke()
            }

            val inLoopFraction = (elapsedNanos - totalLoopsElapsed * baseDurationNanos) / baseDurationNanos
            val offset = (inLoopFraction * frameCount).toInt().coerceIn(0, frameCount - 1)
            val newFrame = if (reverse) endFrame - offset else startFrame + offset
            if (newFrame != lastFrame) {
                lastFrame = newFrame
                currentFrameState.intValue = newFrame
                onStep?.invoke(newFrame, (newFrame + 1).toDouble() / composition.frames.toDouble())
            }
        }
    }
}

@Composable
fun rememberSVGAPlayerState(
    autoPlay: Boolean = true,
    iterations: Int = SVGA_ITERATIONS_INFINITE,
    fillMode: SVGAFillMode = SVGAFillMode.Forward,
    clearsAfterStop: Boolean = false,
    speed: Float = 1f,
    ignoreSystemAnimatorScale: Boolean = true,
): SVGAPlayerState {
    return remember(autoPlay, iterations, fillMode, clearsAfterStop, speed, ignoreSystemAnimatorScale) {
        SVGAPlayerState(
            autoPlay = autoPlay,
            iterations = iterations,
            fillMode = fillMode,
            clearsAfterStop = clearsAfterStop,
            speed = speed,
            ignoreSystemAnimatorScale = ignoreSystemAnimatorScale,
        )
    }
}
