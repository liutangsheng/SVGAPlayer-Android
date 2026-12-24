package com.opensource.svgaplayer.compose.drawer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.StaticLayout
import android.text.TextUtils
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextPainter
import androidx.compose.ui.unit.Constraints
import com.opensource.svgaplayer.compose.audio.SVGASoundManager
import com.opensource.svgaplayer.compose.dynamic.SVGADynamicState
import com.opensource.svgaplayer.compose.entities.SVGAVideoSpriteFrameEntity
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.utils.Pools
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

@SuppressLint("UseKtx")
internal class SVGAComposeDrawer(val composition: SVGAComposition) {

    private val scaleCalculator = SVGAScaleCalculator()
    private val spritePool = Pools.SimplePool<SVGADrawerSprite>(max(1, composition.spriteList.size))
    private val frameSprites = ArrayList<SVGADrawerSprite>(max(1, composition.spriteList.size))
    private val sharedValues = ShareValues()
    private val drawTextCache = HashMap<String, Bitmap>()
    private val matteSprites = HashMap<String, SVGADrawerSprite>()
    private val clickMatrixValues = FloatArray(9)
    private val matrixScaleTempValues = FloatArray(9)
    private val activeMatteBounds = RectF()
    private val tempBoundsRect = RectF()
    private val clickHitRects = LinkedHashMap<String, RectF>()
    private val clickHitRectOrder = ArrayList<String>()

    private class SVGADrawerSprite(
        var matteKey: String? = null,
        var imageKey: String? = null,
        var bitmapKey: String? = null,
        var isMatte: Boolean = false,
        private var rawFrameEntity: SVGAVideoSpriteFrameEntity? = null,
    ) {
        val frameEntity: SVGAVideoSpriteFrameEntity get() = rawFrameEntity!!

        fun reset(
            matteKey: String?,
            imageKey: String?,
            bitmapKey: String?,
            isMatte: Boolean,
            frameEntity: SVGAVideoSpriteFrameEntity,
        ) {
            this.matteKey = matteKey
            this.imageKey = imageKey
            this.bitmapKey = bitmapKey
            this.isMatte = isMatte
            this.rawFrameEntity = frameEntity
        }
    }

    fun drawFrame(
        drawScope: DrawScope,
        frameIndex: Int,
        dynamicState: SVGADynamicState?,
        contentScale: ContentScale,
        alignment: Alignment,
        antiAlias: Boolean,
        textMeasurer: TextMeasurer?,
        playAudioEnabled: Boolean = true,
    ) {
        scaleCalculator.calculate(
            canvasWidth = drawScope.size.width,
            canvasHeight = drawScope.size.height,
            videoWidth = composition.videoSize.width.toFloat(),
            videoHeight = composition.videoSize.height.toFloat(),
            contentScale = contentScale,
            alignment = alignment,
            layoutDirection = drawScope.layoutDirection,
        )

        if ((dynamicState != null) && dynamicState.isTextDirty) {
            drawTextCache.clear()
            dynamicState.isTextDirty = false
        }

        if (playAudioEnabled) {
            playAudio(frameIndex)
        }

        clickHitRectOrder.clear()
        val sprites = requestFrameSprites(frameIndex)
        if (sprites.isEmpty()) return

        drawScope.drawIntoCanvas { composeCanvas ->
            val nativeCanvas = composeCanvas.nativeCanvas
            val canvasWidth = drawScope.size.width
            val canvasHeight = drawScope.size.height
            var saveId = -1
            try {
                if (!composition.hasMatteLayer) {
                    for (index in 0 until sprites.size) {
                        drawSprite(
                            sprite = sprites[index],
                            drawScope = drawScope,
                            nativeCanvas = nativeCanvas,
                            frameIndex = frameIndex,
                            dynamicState = dynamicState,
                            antiAlias = antiAlias,
                            textMeasurer = textMeasurer,
                        )
                    }
                    return@drawIntoCanvas
                }

                matteSprites.clear()
                var skipCurrentMatteGroup = false
                var activeMatteSprite: SVGADrawerSprite? = null

                for (index in 0 until sprites.size) {
                    val drawerSprite = sprites[index]
                    if (drawerSprite.isMatte) {
                        drawerSprite.imageKey?.let { matteSprites[it] = drawerSprite }
                        continue
                    }

                    val isBegin = isMatteBegin(index, sprites)
                    val isEnd = isMatteEnd(index, sprites)

                    if (isBegin) {
                        val matteSprite = matteSprites[drawerSprite.matteKey]
                        activeMatteSprite = matteSprite
                        if (matteSprite != null) {
                            val visible = computeMatteLayerBounds(
                                matteSprite = matteSprite,
                                canvasW = canvasWidth,
                                canvasH = canvasHeight,
                                dynamicState = dynamicState,
                                outBounds = activeMatteBounds,
                            )
                            val hasCallbacks = (dynamicState != null) && (
                                dynamicState.clickAreaKeys.isNotEmpty() ||
                                    dynamicState.dynamicDrawer.isNotEmpty()
                                )
                            if (!visible && !hasCallbacks) {
                                skipCurrentMatteGroup = true
                            } else if (visible) {
                                saveId = nativeCanvas.saveLayer(activeMatteBounds, null)
                            } else {
                                saveId = nativeCanvas.save()
                                nativeCanvas.clipRect(0f, 0f, 0f, 0f)
                            }
                        }
                    }

                    if (!skipCurrentMatteGroup) {
                        drawSprite(
                            sprite = drawerSprite,
                            drawScope = drawScope,
                            nativeCanvas = nativeCanvas,
                            frameIndex = frameIndex,
                            dynamicState = dynamicState,
                            antiAlias = antiAlias,
                            textMeasurer = textMeasurer,
                        )
                    }

                    if (isEnd) {
                        if (skipCurrentMatteGroup) {
                            skipCurrentMatteGroup = false
                        } else if (saveId != -1) {
                            val matteSprite = activeMatteSprite
                            if ((matteSprite != null) && !activeMatteBounds.isEmpty) {
                                val matteSaveId = nativeCanvas.saveLayer(
                                    activeMatteBounds,
                                    sharedValues.shareMattePaint(),
                                )
                                try {
                                    drawSprite(
                                        sprite = matteSprite,
                                        drawScope = drawScope,
                                        nativeCanvas = nativeCanvas,
                                        frameIndex = frameIndex,
                                        dynamicState = dynamicState,
                                        antiAlias = antiAlias,
                                        textMeasurer = textMeasurer,
                                    )
                                } finally {
                                    nativeCanvas.restoreToCount(matteSaveId)
                                }
                            }
                            nativeCanvas.restoreToCount(saveId)
                            saveId = -1
                        }
                        activeMatteSprite = null
                    }
                }
            } finally {
                if (saveId != -1) {
                    nativeCanvas.restoreToCount(saveId)
                }
                releaseFrameSprites(sprites)
            }
        }
    }

    /**
     * Direct native-canvas rendering overload for pixel-parity testing and offscreen rendering.
     */
    internal fun drawFrameToCanvas(
        nativeCanvas: Canvas,
        frameIndex: Int,
        dynamicState: SVGADynamicState?,
        contentScale: ContentScale,
        alignment: Alignment,
        antiAlias: Boolean,
        textMeasurer: TextMeasurer? = null,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
        playAudioEnabled: Boolean = false,
    ) {
        val canvasW = nativeCanvas.width.toFloat()
        val canvasH = nativeCanvas.height.toFloat()
        scaleCalculator.calculate(
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            videoWidth = composition.videoSize.width.toFloat(),
            videoHeight = composition.videoSize.height.toFloat(),
            contentScale = contentScale,
            alignment = alignment,
            layoutDirection = layoutDirection,
        )
        if ((dynamicState != null) && dynamicState.isTextDirty) {
            drawTextCache.clear()
            dynamicState.isTextDirty = false
        }
        if (playAudioEnabled) {
            playAudio(frameIndex)
        }
        clickHitRectOrder.clear()
        val sprites = requestFrameSprites(frameIndex)
        if (sprites.isEmpty()) return

        var saveId = -1
        try {
            if (!composition.hasMatteLayer) {
                for (index in 0 until sprites.size) {
                    drawSpriteNativeOnly(
                        sprite = sprites[index],
                        nativeCanvas = nativeCanvas,
                        dynamicState = dynamicState,
                        antiAlias = antiAlias,
                        textMeasurer = textMeasurer,
                    )
                }
                return
            }

            matteSprites.clear()
            var skipCurrentMatteGroup = false
            var activeMatteSprite: SVGADrawerSprite? = null
            for (index in 0 until sprites.size) {
                val drawerSprite = sprites[index]
                if (drawerSprite.isMatte) {
                    drawerSprite.imageKey?.let { matteSprites[it] = drawerSprite }
                    continue
                }
                val isBegin = isMatteBegin(index, sprites)
                val isEnd = isMatteEnd(index, sprites)
                if (isBegin) {
                    val matteSprite = matteSprites[drawerSprite.matteKey]
                    activeMatteSprite = matteSprite
                    if (matteSprite != null) {
                        val visible = computeMatteLayerBounds(
                            matteSprite = matteSprite,
                            canvasW = canvasW,
                            canvasH = canvasH,
                            dynamicState = dynamicState,
                            outBounds = activeMatteBounds,
                        )
                        val hasCallbacks = (dynamicState != null) && dynamicState.clickAreaKeys.isNotEmpty()
                        if (!visible && !hasCallbacks) {
                            skipCurrentMatteGroup = true
                        } else if (visible) {
                            saveId = nativeCanvas.saveLayer(activeMatteBounds, null)
                        } else {
                            saveId = nativeCanvas.save()
                            nativeCanvas.clipRect(0f, 0f, 0f, 0f)
                        }
                    }
                }
                if (!skipCurrentMatteGroup) {
                    drawSpriteNativeOnly(
                        sprite = drawerSprite,
                        nativeCanvas = nativeCanvas,
                        dynamicState = dynamicState,
                        antiAlias = antiAlias,
                        textMeasurer = textMeasurer,
                    )
                }
                if (isEnd) {
                    if (skipCurrentMatteGroup) {
                        skipCurrentMatteGroup = false
                    } else if (saveId != -1) {
                        val matteSprite = activeMatteSprite
                        if ((matteSprite != null) && !activeMatteBounds.isEmpty) {
                            val matteSaveId = nativeCanvas.saveLayer(
                                activeMatteBounds,
                                sharedValues.shareMattePaint(),
                            )
                            try {
                                drawSpriteNativeOnly(
                                    sprite = matteSprite,
                                    nativeCanvas = nativeCanvas,
                                    dynamicState = dynamicState,
                                    antiAlias = antiAlias,
                                    textMeasurer = textMeasurer,
                                )
                            } finally {
                                nativeCanvas.restoreToCount(matteSaveId)
                            }
                        }
                        nativeCanvas.restoreToCount(saveId)
                        saveId = -1
                    }
                    activeMatteSprite = null
                }
            }
        } finally {
            if (saveId != -1) {
                nativeCanvas.restoreToCount(saveId)
            }
            releaseFrameSprites(sprites)
        }
    }

    fun findHitClickArea(x: Float, y: Float): String? {
        for (i in clickHitRectOrder.size - 1 downTo 0) {
            val key = clickHitRectOrder[i]
            val rect = clickHitRects[key] ?: continue
            if (rect.contains(x, y)) {
                return key
            }
        }
        return null
    }

    fun clearTextCache() {
        drawTextCache.clear()
    }

    private fun requestFrameSprites(frameIndex: Int): List<SVGADrawerSprite> {
        frameSprites.clear()
        if (frameIndex < 0) return frameSprites
        val spriteList = composition.spriteList
        for (i in 0 until spriteList.size) {
            val sprite = spriteList[i]
            if ((frameIndex < sprite.frames.size) && (sprite.imageKey != null)) {
                val frame = sprite.frames[frameIndex]
                if (!sprite.isMatte && (frame.alpha <= 0.0)) continue
                val drawerSprite = (spritePool.acquire() ?: SVGADrawerSprite()).apply {
                    reset(
                        matteKey = sprite.matteKey,
                        imageKey = sprite.imageKey,
                        bitmapKey = sprite.bitmapKey,
                        isMatte = sprite.isMatte,
                        frameEntity = frame,
                    )
                }
                frameSprites.add(drawerSprite)
            }
        }
        return frameSprites
    }

    private fun releaseFrameSprites(sprites: List<SVGADrawerSprite>) {
        for (i in 0 until sprites.size) {
            spritePool.release(sprites[i])
        }
        if (sprites === frameSprites) {
            frameSprites.clear()
        }
    }

    private fun isMatteBegin(spriteIndex: Int, sprites: List<SVGADrawerSprite>): Boolean {
        val sprite = sprites[spriteIndex]
        if (sprite.isMatte) return false
        val matteKey = sprite.matteKey
        if (matteKey.isNullOrEmpty() || (spriteIndex <= 0)) return false
        val lastSprite = sprites[spriteIndex - 1]
        return lastSprite.isMatte || lastSprite.matteKey.isNullOrEmpty() || (lastSprite.matteKey != matteKey)
    }

    private fun isMatteEnd(spriteIndex: Int, sprites: List<SVGADrawerSprite>): Boolean {
        val sprite = sprites[spriteIndex]
        if (sprite.isMatte) return false
        val matteKey = sprite.matteKey
        if (matteKey.isNullOrEmpty()) return false
        if (spriteIndex == sprites.size - 1) return true
        val nextSprite = sprites[spriteIndex + 1]
        return nextSprite.isMatte || nextSprite.matteKey.isNullOrEmpty() || (nextSprite.matteKey != matteKey)
    }

    private fun computeMatteLayerBounds(
        matteSprite: SVGADrawerSprite,
        canvasW: Float,
        canvasH: Float,
        dynamicState: SVGADynamicState?,
        outBounds: RectF,
    ): Boolean {
        outBounds.setEmpty()
        if ((canvasW <= 0f) || (canvasH <= 0f)) return false
        if (matteSprite.frameEntity.alpha <= 0.0) return false
        val imageKey = matteSprite.imageKey
        if ((imageKey != null) && (dynamicState != null) && dynamicState.dynamicDrawer.containsKey(imageKey)) {
            outBounds.set(0f, 0f, canvasW, canvasH)
            return true
        }

        val frameMatrix = shareFrameMatrix(matteSprite.frameEntity.transform)
        val isImageHidden = (imageKey != null) &&
            (dynamicState != null) &&
            dynamicState.dynamicHidden.isNotEmpty() &&
            (dynamicState.dynamicHidden[imageKey] == true)
        if (!isImageHidden) {
            val bitmapKey = matteSprite.bitmapKey
            val drawingBitmap = bitmapKey?.let { key ->
                val dynamicBitmap = if ((dynamicState != null) && dynamicState.dynamicImage.isNotEmpty()) {
                    dynamicState.dynamicImage[key]
                } else {
                    null
                }
                dynamicBitmap ?: composition.imageMap[key]
            }
            if ((drawingBitmap != null) && !drawingBitmap.isRecycled && (drawingBitmap.width > 0) && (drawingBitmap.height > 0)) {
                val layout = matteSprite.frameEntity.layout
                tempBoundsRect.set(0f, 0f, layout.width.toFloat(), layout.height.toFloat())
                tempBoundsRect.sort()
                frameMatrix.mapRect(tempBoundsRect)
                outBounds.union(tempBoundsRect)
            }
        }

        val shapes = matteSprite.frameEntity.shapes
        if (shapes.isNotEmpty()) {
            var scaleComputed = false
            var cachedScale = 0f
            for (i in 0 until shapes.size) {
                val shape = shapes[i]
                val styles = shape.styles
                val hasFill = (styles?.fill ?: 0) != 0
                val strokeWidth = styles?.strokeWidth ?: 0f
                if (!hasFill && (strokeWidth <= 0f)) continue
                val localBounds = shape.getShapeBounds() ?: continue
                val shapeMatrix = sharedValues.sharedMatrix2()
                shape.transform?.let { shapeMatrix.postConcat(it) }
                shapeMatrix.postConcat(frameMatrix)
                tempBoundsRect.set(localBounds)
                shapeMatrix.mapRect(tempBoundsRect)
                if (strokeWidth > 0f) {
                    if (!scaleComputed) {
                        cachedScale = matrixScale(frameMatrix)
                        scaleComputed = true
                    }
                    val strokePx = strokeWidth * cachedScale
                    val pad = if (strokePx <= 0f) {
                        1f
                    } else {
                        val lineJoin = styles?.lineJoin
                        val lineCap = styles?.lineCap
                        if ((lineJoin == null) || lineJoin.equals("miter", ignoreCase = true)) {
                            val rawMiter = styles?.miterLimit ?: 0
                            val effectiveMiter = when {
                                rawMiter < 0 -> 4.0f
                                rawMiter > 0 -> (rawMiter * cachedScale).coerceAtLeast(1.5f)
                                else -> 1.5f
                            }
                            (strokePx * 0.5f * effectiveMiter).coerceAtLeast(strokePx * 0.75f)
                        } else if (lineCap.equals("square", ignoreCase = true)) {
                            strokePx * 0.75f
                        } else {
                            strokePx * 0.5f
                        }
                    }
                    tempBoundsRect.inset(-pad, -pad)
                }
                outBounds.union(tempBoundsRect)
            }
        }

        if (outBounds.isEmpty) return false

        outBounds.inset(-2f, -2f)
        if (!outBounds.intersect(0f, 0f, canvasW, canvasH)) {
            outBounds.setEmpty()
            return false
        }

        val left = floor(outBounds.left).coerceAtLeast(0f)
        val top = floor(outBounds.top).coerceAtLeast(0f)
        val rawW = (ceil(outBounds.right) - left).toInt().coerceAtLeast(1)
        val rawH = (ceil(outBounds.bottom) - top).toInt().coerceAtLeast(1)
        val bucketW = ((rawW + 31) and 31.inv()).toFloat().coerceAtMost(canvasW)
        val bucketH = ((rawH + 31) and 31.inv()).toFloat().coerceAtMost(canvasH)

        var adjustedLeft = left
        var right = left + bucketW
        if (right > canvasW) {
            right = canvasW
            adjustedLeft = (canvasW - bucketW).coerceAtLeast(0f)
        }

        var adjustedTop = top
        var bottom = top + bucketH
        if (bottom > canvasH) {
            bottom = canvasH
            adjustedTop = (canvasH - bucketH).coerceAtLeast(0f)
        }

        outBounds.set(adjustedLeft, adjustedTop, right, bottom)
        return !outBounds.isEmpty
    }

    private fun playAudio(frameIndex: Int) {
        val audioList = composition.audioList
        if (audioList.isEmpty()) return
        var hasEvent = false
        for (i in 0 until audioList.size) {
            val audio = audioList[i]
            if (audio.startFrame == frameIndex) {
                audio.pendingPlayCount.incrementAndGet()
                hasEvent = true
            } else if ((audio.endFrame == frameIndex) ||
                ((audio.endFrame < frameIndex) && ((audio.pendingPlayCount.get() > 0) || (audio.playID != null)))
            ) {
                hasEvent = true
            }
        }
        if (!hasEvent) return
        val generation = composition.audioGeneration.get()
        val soundPool = composition.soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (soundPool == null) && SVGASoundManager.isInit()
            val isValid = composition.audioGeneration.get() == generation
            val customVolume = composition.audioVolume
            for (i in 0 until audioList.size) {
                val audio = audioList[i]
                if (audio.startFrame == frameIndex) {
                    try {
                        if (isValid) {
                            audio.playID?.let { prevPlayId ->
                                if (useSoundManager) {
                                    SVGASoundManager.stop(prevPlayId)
                                } else {
                                    soundPool?.stop(prevPlayId)
                                }
                                audio.playID = null
                            }
                            audio.soundID?.let { soundId ->
                                audio.playID = if (useSoundManager) {
                                    SVGASoundManager.play(soundId, customVolume)
                                } else {
                                    val vol = customVolume ?: 1.0f
                                    soundPool?.play(soundId, vol, vol, 1, 0, 1.0f)
                                }
                            }
                        }
                    } finally {
                        audio.pendingPlayCount.decrementAndGet()
                    }
                }
                if (audio.endFrame <= frameIndex) {
                    audio.playID?.let { playId ->
                        if (useSoundManager) {
                            SVGASoundManager.stop(playId)
                        } else {
                            soundPool?.stop(playId)
                        }
                    }
                    audio.playID = null
                }
            }
        }
    }

    private fun shareFrameMatrix(transform: Matrix): Matrix {
        val matrix = sharedValues.sharedMatrix()
        matrix.postScale(scaleCalculator.scaleFx, scaleCalculator.scaleFy)
        matrix.postTranslate(scaleCalculator.tranFx, scaleCalculator.tranFy)
        matrix.preConcat(transform)
        return matrix
    }

    private fun drawSprite(
        sprite: SVGADrawerSprite,
        drawScope: DrawScope,
        nativeCanvas: Canvas,
        frameIndex: Int,
        dynamicState: SVGADynamicState?,
        antiAlias: Boolean,
        textMeasurer: TextMeasurer?,
    ) {
        drawImage(sprite, nativeCanvas, dynamicState, antiAlias, textMeasurer)
        drawShape(sprite, nativeCanvas, antiAlias)
        drawDynamic(sprite, drawScope, nativeCanvas, frameIndex, dynamicState)
    }

    private fun drawSpriteNativeOnly(
        sprite: SVGADrawerSprite,
        nativeCanvas: Canvas,
        dynamicState: SVGADynamicState?,
        antiAlias: Boolean,
        textMeasurer: TextMeasurer?,
    ) {
        drawImage(sprite, nativeCanvas, dynamicState, antiAlias, textMeasurer)
        drawShape(sprite, nativeCanvas, antiAlias)
    }

    private fun drawImage(
        sprite: SVGADrawerSprite,
        canvas: Canvas,
        dynamicState: SVGADynamicState?,
        antiAlias: Boolean,
        textMeasurer: TextMeasurer?,
    ) {
        val imageKey = sprite.imageKey ?: return
        if ((dynamicState != null) && dynamicState.dynamicHidden.isNotEmpty() && (dynamicState.dynamicHidden[imageKey] == true)) {
            return
        }
        val bitmapKey = sprite.bitmapKey ?: return
        val dynamicBitmap = if ((dynamicState != null) && dynamicState.dynamicImage.isNotEmpty()) {
            dynamicState.dynamicImage[bitmapKey]
        } else {
            null
        }
        val drawingBitmap = dynamicBitmap ?: composition.imageMap[bitmapKey] ?: return
        if (drawingBitmap.isRecycled || (drawingBitmap.width <= 0) || (drawingBitmap.height <= 0)) {
            return
        }

        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        val paint = sharedValues.sharedPaint()
        paint.isAntiAlias = antiAlias
        paint.isFilterBitmap = antiAlias
        paint.alpha = (sprite.frameEntity.alpha * 255).toInt()

        val scaleX = (sprite.frameEntity.layout.width / drawingBitmap.width).toFloat()
        val scaleY = (sprite.frameEntity.layout.height / drawingBitmap.height).toFloat()
        val maskPath = sprite.frameEntity.maskPath
        val hasClickKeys = (dynamicState != null) && dynamicState.clickAreaKeys.isNotEmpty()
        val hasText = (dynamicState != null) && dynamicState.hasDynamicText()
        if (maskPath != null) {
            canvas.save()
            canvas.concat(frameMatrix)
            canvas.clipPath(maskPath.getPath())
            canvas.scale(scaleX, scaleY)
            canvas.drawBitmap(drawingBitmap, 0f, 0f, paint)
            canvas.restore()
            if (hasClickKeys || hasText) {
                frameMatrix.preScale(scaleX, scaleY)
            }
        } else {
            frameMatrix.preScale(scaleX, scaleY)
            canvas.drawBitmap(drawingBitmap, frameMatrix, paint)
        }

        if (hasClickKeys && dynamicState.clickAreaKeys.contains(imageKey)) {
            frameMatrix.getValues(clickMatrixValues)
            val rect = clickHitRects.getOrPut(imageKey) { RectF() }
            rect.set(
                clickMatrixValues[2],
                clickMatrixValues[5],
                drawingBitmap.width * clickMatrixValues[0] + clickMatrixValues[2],
                drawingBitmap.height * clickMatrixValues[4] + clickMatrixValues[5],
            )
            rect.sort()
            clickHitRectOrder.add(imageKey)
        }
        if (hasText) {
            drawTextOnBitmap(canvas, drawingBitmap, sprite, frameMatrix, dynamicState, antiAlias, textMeasurer)
        }
    }

    private fun drawTextOnBitmap(
        canvas: Canvas,
        drawingBitmap: Bitmap,
        sprite: SVGADrawerSprite,
        frameMatrix: Matrix,
        dynamicState: SVGADynamicState,
        antiAlias: Boolean,
        textMeasurer: TextMeasurer?,
    ) {
        if ((drawingBitmap.width <= 0) || (drawingBitmap.height <= 0)) return
        val imageKey = sprite.imageKey ?: return
        var textBitmap: Bitmap? = null

        dynamicState.dynamicComposeText[imageKey]?.let { textSpec ->
            textBitmap = drawTextCache[imageKey] ?: run {
                val measurer = textMeasurer ?: return@let
                val layoutResult = measurer.measure(
                    text = textSpec.text,
                    style = textSpec.style,
                    overflow = textSpec.overflow,
                    maxLines = textSpec.maxLines,
                    constraints = Constraints(maxWidth = drawingBitmap.width),
                )
                val bitmap = Bitmap.createBitmap(
                    drawingBitmap.width,
                    drawingBitmap.height,
                    Bitmap.Config.ARGB_8888,
                )
                val textCanvas = Canvas(bitmap)
                val dx = ((drawingBitmap.width - layoutResult.size.width) / 2f).coerceAtLeast(0f)
                val dy = ((drawingBitmap.height - layoutResult.size.height) / 2f).coerceAtLeast(0f)
                textCanvas.translate(dx, dy)
                TextPainter.paint(ComposeCanvas(textCanvas), layoutResult)
                drawTextCache[imageKey] = bitmap
                bitmap
            }
        }

        if (textBitmap == null) {
            dynamicState.dynamicText[imageKey]?.let { drawingText ->
                dynamicState.dynamicTextPaint[imageKey]?.let { drawingTextPaint ->
                    textBitmap = drawTextCache[imageKey] ?: run {
                        val bitmap = Bitmap.createBitmap(
                            drawingBitmap.width,
                            drawingBitmap.height,
                            Bitmap.Config.ARGB_8888,
                        )
                        val drawRect = Rect(0, 0, drawingBitmap.width, drawingBitmap.height)
                        val textCanvas = Canvas(bitmap)
                        drawingTextPaint.isAntiAlias = true
                        val fontMetrics = drawingTextPaint.fontMetrics
                        val baseLineY = drawRect.centerY() - fontMetrics.top / 2f - fontMetrics.bottom / 2f
                        textCanvas.drawText(drawingText, drawRect.centerX().toFloat(), baseLineY, drawingTextPaint)
                        drawTextCache[imageKey] = bitmap
                        bitmap
                    }
                }
            }
        }

        if (textBitmap == null) {
            dynamicState.dynamicBoringLayoutText[imageKey]?.let { layout ->
                textBitmap = drawTextCache[imageKey] ?: run {
                    layout.paint.isAntiAlias = true
                    val bitmap = Bitmap.createBitmap(
                        drawingBitmap.width,
                        drawingBitmap.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    val textCanvas = Canvas(bitmap)
                    textCanvas.translate(0f, ((drawingBitmap.height - layout.height) / 2).toFloat())
                    layout.draw(textCanvas)
                    drawTextCache[imageKey] = bitmap
                    bitmap
                }
            }
        }

        if (textBitmap == null) {
            dynamicState.dynamicStaticLayoutText[imageKey]?.let { staticLayout ->
                textBitmap = drawTextCache[imageKey] ?: run {
                    staticLayout.paint.isAntiAlias = true
                    val lineMax = getStaticLayoutMaxLines(staticLayout)
                    val layout = StaticLayout.Builder
                        .obtain(
                            staticLayout.text,
                            0,
                            staticLayout.text.length,
                            staticLayout.paint,
                            drawingBitmap.width,
                        )
                        .setAlignment(staticLayout.alignment)
                        .setMaxLines(lineMax)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .build()
                    val bitmap = Bitmap.createBitmap(
                        drawingBitmap.width,
                        drawingBitmap.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    val textCanvas = Canvas(bitmap)
                    textCanvas.translate(0f, ((drawingBitmap.height - layout.height) / 2).toFloat())
                    layout.draw(textCanvas)
                    drawTextCache[imageKey] = bitmap
                    bitmap
                }
            }
        }

        textBitmap?.let { bitmap ->
            val paint = sharedValues.sharedPaint()
            paint.isAntiAlias = antiAlias
            paint.alpha = (sprite.frameEntity.alpha * 255).toInt()
            val maskPath = sprite.frameEntity.maskPath
            if (maskPath != null) {
                canvas.save()
                canvas.concat(frameMatrix)
                canvas.clipRect(0, 0, drawingBitmap.width, drawingBitmap.height)
                paint.shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                canvas.drawPath(maskPath.getPath(), paint)
                canvas.restore()
            } else {
                paint.isFilterBitmap = antiAlias
                canvas.drawBitmap(bitmap, frameMatrix, paint)
            }
        }
    }

    @SuppressLint("DiscouragedPrivateApi", "PrivateApi")
    private fun getStaticLayoutMaxLines(staticLayout: StaticLayout): Int {
        return try {
            val field = StaticLayout::class.java.getDeclaredField("mMaximumVisibleLineCount")
            field.isAccessible = true
            field.getInt(staticLayout)
        } catch (_: Exception) {
            Int.MAX_VALUE
        }
    }

    private fun drawShape(sprite: SVGADrawerSprite, canvas: Canvas, antiAlias: Boolean) {
        val shapes = sprite.frameEntity.shapes
        if (shapes.isEmpty()) return
        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        val maskPath = sprite.frameEntity.maskPath
        val frameAlpha = (sprite.frameEntity.alpha * 255).toInt()
        val clampedAlpha = frameAlpha.coerceIn(0, 255)
        for (i in 0 until shapes.size) {
            val shape = shapes[i]
            shape.buildPath()
            val baseShapePath = shape.shapePath ?: continue
            val styles = shape.styles
            val fillColor = styles?.fill ?: 0x00000000
            val strokeWidth = styles?.strokeWidth ?: 0f
            if ((fillColor == 0x00000000) && (strokeWidth <= 0f)) continue

            val paint = sharedValues.sharedPaint()
            paint.isAntiAlias = antiAlias
            paint.alpha = frameAlpha
            if (fillColor != 0x00000000) {
                paint.style = Paint.Style.FILL
                paint.color = fillColor
                if (clampedAlpha != 255) {
                    paint.alpha = clampedAlpha
                }
                canvas.save()
                canvas.concat(frameMatrix)
                maskPath?.let { canvas.clipPath(it.getPath()) }
                shape.transform?.let { canvas.concat(it) }
                canvas.drawPath(baseShapePath, paint)
                canvas.restore()
            }
            if (strokeWidth > 0f) {
                paint.alpha = frameAlpha
                paint.style = Paint.Style.STROKE
                styles?.stroke?.let { strokeColor ->
                    paint.color = strokeColor
                    if (clampedAlpha != 255) {
                        paint.alpha = clampedAlpha
                    }
                }
                val path = sharedValues.sharedPath()
                path.set(baseShapePath)
                val shapeMatrix = sharedValues.sharedMatrix2()
                shape.transform?.let { shapeMatrix.postConcat(it) }
                shapeMatrix.postConcat(frameMatrix)
                path.transform(shapeMatrix)
                val scale = matrixScale(frameMatrix)
                paint.strokeWidth = strokeWidth * scale
                styles?.lineCap?.let { lineCap ->
                    when {
                        lineCap.equals("butt", ignoreCase = true) -> paint.strokeCap = Paint.Cap.BUTT
                        lineCap.equals("round", ignoreCase = true) -> paint.strokeCap = Paint.Cap.ROUND
                        lineCap.equals("square", ignoreCase = true) -> paint.strokeCap = Paint.Cap.SQUARE
                    }
                }
                styles?.lineJoin?.let { lineJoin ->
                    when {
                        lineJoin.equals("miter", ignoreCase = true) -> paint.strokeJoin = Paint.Join.MITER
                        lineJoin.equals("round", ignoreCase = true) -> paint.strokeJoin = Paint.Join.ROUND
                        lineJoin.equals("bevel", ignoreCase = true) -> paint.strokeJoin = Paint.Join.BEVEL
                    }
                }
                styles?.miterLimit?.let { miterLimit ->
                    paint.strokeMiter = miterLimit.toFloat() * scale
                }
                shape.getDashPathEffect(scale)?.let { dash ->
                    paint.pathEffect = dash
                }
                if (maskPath != null) {
                    canvas.save()
                    val clip = sharedValues.sharedPath2()
                    maskPath.buildPath(clip)
                    clip.transform(frameMatrix)
                    canvas.clipPath(clip)
                    canvas.drawPath(path, paint)
                    canvas.restore()
                } else {
                    canvas.drawPath(path, paint)
                }
            }
        }
    }

    private fun matrixScale(matrix: Matrix): Float {
        matrix.getValues(matrixScaleTempValues)
        if (matrixScaleTempValues[0] == 0f) return 0f
        var a = matrixScaleTempValues[0].toDouble()
        var b = matrixScaleTempValues[3].toDouble()
        var c = matrixScaleTempValues[1].toDouble()
        var d = matrixScaleTempValues[4].toDouble()
        if (a * d == b * c) return 0f
        var scaleX = sqrt(a * a + b * b)
        a /= scaleX
        b /= scaleX
        val skew = a * c + b * d
        c -= a * skew
        d -= b * skew
        val scaleY = sqrt(c * c + d * d)
        if (a * d < b * c) {
            scaleX = -scaleX
        }
        return if (scaleCalculator.ratioX) abs(scaleX.toFloat()) else abs(scaleY.toFloat())
    }

    private fun drawDynamic(
        sprite: SVGADrawerSprite,
        drawScope: DrawScope,
        nativeCanvas: Canvas,
        frameIndex: Int,
        dynamicState: SVGADynamicState?,
    ) {
        if ((dynamicState == null) || dynamicState.dynamicDrawer.isEmpty()) return
        val imageKey = sprite.imageKey ?: return
        val drawer = dynamicState.dynamicDrawer[imageKey] ?: return
        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        val spriteSize = Size(
            sprite.frameEntity.layout.width.toFloat(),
            sprite.frameEntity.layout.height.toFloat(),
        )
        nativeCanvas.save()
        try {
            nativeCanvas.concat(frameMatrix)
            drawer.invoke(drawScope, frameIndex, spriteSize)
        } finally {
            nativeCanvas.restore()
        }
    }

    private class ShareValues {
        private val sharedPaint = Paint()
        private val sharedPath = Path()
        private val sharedPath2 = Path()
        private val sharedMatrix = Matrix()
        private val sharedMatrix2 = Matrix()
        private val shareMattePaint = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }

        fun sharedPaint(): Paint {
            sharedPaint.reset()
            return sharedPaint
        }

        fun sharedPath(): Path {
            sharedPath.rewind()
            return sharedPath
        }

        fun sharedPath2(): Path {
            sharedPath2.rewind()
            return sharedPath2
        }

        fun sharedMatrix(): Matrix {
            sharedMatrix.reset()
            return sharedMatrix
        }

        fun sharedMatrix2(): Matrix {
            sharedMatrix2.reset()
            return sharedMatrix2
        }

        fun shareMattePaint(): Paint = shareMattePaint
    }
}
