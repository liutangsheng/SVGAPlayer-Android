package com.opensource.svgaplayer.drawer

import android.annotation.SuppressLint
import android.graphics.*
import android.text.StaticLayout
import android.text.TextUtils
import android.widget.ImageView
import com.opensource.svgaplayer.SVGADynamicEntity
import com.opensource.svgaplayer.SVGASoundManager
import com.opensource.svgaplayer.SVGAVideoEntity
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Created by cuiminghui on 2017/3/29.
 */

internal class SVGACanvasDrawer(videoItem: SVGAVideoEntity, val dynamicItem: SVGADynamicEntity) : SGVADrawer(videoItem) {

    private val sharedValues = ShareValues()
    private val drawTextCache: HashMap<String, Bitmap> = hashMapOf()
    private val matteSprites = HashMap<String, SVGADrawerSprite>()
    private val clickMatrixValues = FloatArray(9)
    private val activeMatteBounds = RectF()
    private val tempBoundsRect = RectF()

    override fun drawFrame(canvas: Canvas, frameIndex: Int, scaleType: ImageView.ScaleType) {
        super.drawFrame(canvas, frameIndex, scaleType)
        if (dynamicItem.isTextDirty) {
            this.drawTextCache.clear()
            dynamicItem.isTextDirty = false
        }
        playAudio(frameIndex)
        val sprites = requestFrameSprites(frameIndex)
        if (sprites.isEmpty()) return

        var saveID = -1
        try {
            val hasMatteLayer = videoItem.hasMatteLayer
            if (!hasMatteLayer) {
                for (index in 0 until sprites.size) {
                    drawSprite(sprites[index], canvas, frameIndex)
                }
                return
            }

            matteSprites.clear()
            var skipCurrentMatteGroup = false
            var activeMatteSprite: SVGADrawerSprite? = null

            for (index in 0 until sprites.size) {
                val svgaDrawerSprite = sprites[index]
                if (svgaDrawerSprite.isMatte) {
                    svgaDrawerSprite.imageKey?.let { matteSprites[it] = svgaDrawerSprite }
                    continue
                }

                val isBegin = isMatteBegin(index, sprites)
                val isEnd = isMatteEnd(index, sprites)

                if (isBegin) {
                    val matteSprite = matteSprites[svgaDrawerSprite.matteKey]
                    activeMatteSprite = matteSprite
                    if (matteSprite != null) {
                        val visible = computeMatteLayerBounds(matteSprite, canvas, activeMatteBounds)
                        val hasCallbacks = dynamicItem.dynamicIClickArea.isNotEmpty() ||
                            dynamicItem.dynamicDrawer.isNotEmpty() ||
                            dynamicItem.dynamicDrawerSized.isNotEmpty()
                        if (!visible && !hasCallbacks) {
                            skipCurrentMatteGroup = true
                        } else if (visible) {
                            saveID = canvas.saveLayer(activeMatteBounds, null)
                        } else {
                            // Matte is invisible/offscreen, but click/dynamic callbacks must still run
                            saveID = canvas.save()
                            canvas.clipRect(0f, 0f, 0f, 0f)
                        }
                    }
                }

                if (!skipCurrentMatteGroup) {
                    drawSprite(svgaDrawerSprite, canvas, frameIndex)
                }

                if (isEnd) {
                    if (skipCurrentMatteGroup) {
                        skipCurrentMatteGroup = false
                    } else if (saveID != -1) {
                        val matteSprite = activeMatteSprite
                        if ((matteSprite != null) && !activeMatteBounds.isEmpty) {
                            val matteSaveID = canvas.saveLayer(activeMatteBounds, sharedValues.shareMattePaint())
                            drawSprite(matteSprite, canvas, frameIndex)
                            canvas.restoreToCount(matteSaveID)
                            canvas.restoreToCount(saveID)
                        } else {
                            canvas.restoreToCount(saveID)
                        }
                        saveID = -1
                    }
                    activeMatteSprite = null
                }
            }
        } finally {
            if (saveID != -1) {
                canvas.restoreToCount(saveID)
            }
            releaseFrameSprites(sprites)
        }
    }

    private fun isMatteBegin(spriteIndex: Int, sprites: List<SVGADrawerSprite>): Boolean {
        val sprite = sprites[spriteIndex]
        if (sprite.isMatte) {
            return false
        }
        val matteKey = sprite.matteKey
        if (matteKey.isNullOrEmpty() || spriteIndex <= 0) {
            return false
        }
        val lastSprite = sprites[spriteIndex - 1]
        val lastMatteKey = lastSprite.matteKey
        return lastSprite.isMatte || lastMatteKey.isNullOrEmpty() || lastMatteKey != matteKey
    }

    private fun isMatteEnd(spriteIndex: Int, sprites: List<SVGADrawerSprite>): Boolean {
        val sprite = sprites[spriteIndex]
        if (sprite.isMatte) {
            return false
        }
        val matteKey = sprite.matteKey
        if (matteKey.isNullOrEmpty()) {
            return false
        }
        if (spriteIndex == sprites.size - 1) {
            return true
        }
        val nextSprite = sprites[spriteIndex + 1]
        val nextMatteKey = nextSprite.matteKey
        return nextSprite.isMatte || nextMatteKey.isNullOrEmpty() || nextMatteKey != matteKey
    }

    /**
     * Computes a tight, conservative screen-space bounding rect for [matteSprite],
     * intersected with [canvas] and rounded to 32px dimensions for stable GPU FBO reuse.
     * Returns false if the matte is completely invisible or outside the canvas.
     */
    private fun computeMatteLayerBounds(
        matteSprite: SVGADrawerSprite,
        canvas: Canvas,
        outBounds: RectF,
    ): Boolean {
        outBounds.setEmpty()
        val canvasW = canvas.width.toFloat()
        val canvasH = canvas.height.toFloat()
        if (canvasW <= 0f || canvasH <= 0f) {
            return false
        }
        if (matteSprite.frameEntity.alpha <= 0.0) {
            return false
        }
        val imageKey = matteSprite.imageKey
        if (imageKey != null &&
            (dynamicItem.dynamicDrawer.containsKey(imageKey) || dynamicItem.dynamicDrawerSized.containsKey(imageKey))
        ) {
            outBounds.set(0f, 0f, canvasW, canvasH)
            return true
        }

        val frameMatrix = shareFrameMatrix(matteSprite.frameEntity.transform)
        val isImageHidden = imageKey != null &&
            dynamicItem.dynamicHidden.isNotEmpty() &&
            dynamicItem.dynamicHidden[imageKey] == true
        if (!isImageHidden) {
            val bitmapKey = matteSprite.bitmapKey
            val drawingBitmap = bitmapKey?.let { key ->
                (if (dynamicItem.dynamicImage.isNotEmpty()) dynamicItem.dynamicImage[key] else null)
                    ?: videoItem.imageMap[key]
            }
            if (drawingBitmap != null && !drawingBitmap.isRecycled && drawingBitmap.width > 0 && drawingBitmap.height > 0) {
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
                if (!hasFill && strokeWidth <= 0f) {
                    continue
                }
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
                        // Android Paint renders strokeWidth == 0f as a 1px hairline stroke
                        1f
                    } else {
                        val lineJoin = styles?.lineJoin
                        val lineCap = styles?.lineCap
                        if (lineJoin == null || lineJoin.equals("miter", ignoreCase = true)) {
                            val rawMiter = styles?.miterLimit ?: 0
                            // drawShape sets paint.strokeMiter = miterLimit * scale; negative values are ignored by Paint (default 4.0f)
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

        if (outBounds.isEmpty) {
            return false
        }

        // Expand slightly for anti-aliasing / bilinear filter edge safety
        outBounds.inset(-2f, -2f)
        if (!outBounds.intersect(0f, 0f, canvasW, canvasH)) {
            outBounds.setEmpty()
            return false
        }

        // Stabilize offscreen layer width/height to 32px multiples to avoid GPU scratch FBO churn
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
        val audioList = this.videoItem.audioList
        if (audioList.isEmpty()) return
        var hasEvent = false
        for (i in 0 until audioList.size) {
            val audio = audioList[i]
            if (audio.startFrame == frameIndex) {
                audio.pendingPlayCount.incrementAndGet()
                hasEvent = true
            } else if (audio.endFrame == frameIndex ||
                // Read pendingPlayCount BEFORE playID to pair with executor's write-playID-then-decrement order
                (audio.endFrame < frameIndex && (audio.pendingPlayCount.get() > 0 || audio.playID != null))
            ) {
                hasEvent = true
            }
        }
        if (!hasEvent) return
        val generation = this.videoItem.audioGeneration.get()
        val soundPool = this.videoItem.soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = soundPool == null && SVGASoundManager.isInit()
            val isValid = this.videoItem.audioGeneration.get() == generation
            val customVolume = this.videoItem.audioVolume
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
                            audio.soundID?.let { soundID ->
                                audio.playID = if (useSoundManager) {
                                    SVGASoundManager.play(soundID, customVolume)
                                } else {
                                    val vol = customVolume ?: 1.0f
                                    soundPool?.play(soundID, vol, vol, 1, 0, 1.0f)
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
        val matrix = this.sharedValues.sharedMatrix()
        matrix.postScale(scaleInfo.scaleFx, scaleInfo.scaleFy)
        matrix.postTranslate(scaleInfo.tranFx, scaleInfo.tranFy)
        matrix.preConcat(transform)
        return matrix
    }

    private fun drawSprite(sprite: SVGADrawerSprite, canvas: Canvas, frameIndex: Int) {
        drawImage(sprite, canvas)
        drawShape(sprite, canvas)
        drawDynamic(sprite, canvas, frameIndex)
    }

    private fun drawImage(sprite: SVGADrawerSprite, canvas: Canvas) {
        val imageKey = sprite.imageKey ?: return
        if (dynamicItem.dynamicHidden.isNotEmpty() && dynamicItem.dynamicHidden[imageKey] == true) {
            return
        }
        val bitmapKey = sprite.bitmapKey ?: return
        val drawingBitmap = (if (dynamicItem.dynamicImage.isNotEmpty()) dynamicItem.dynamicImage[bitmapKey] else null)
            ?: videoItem.imageMap[bitmapKey]
            ?: return
        if (drawingBitmap.isRecycled || drawingBitmap.width <= 0 || drawingBitmap.height <= 0) {
            return
        }
        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        val paint = this.sharedValues.sharedPaint()
        paint.isAntiAlias = videoItem.antiAlias
        paint.isFilterBitmap = videoItem.antiAlias
        paint.alpha = (sprite.frameEntity.alpha * 255).toInt()

        val scaleX = (sprite.frameEntity.layout.width / drawingBitmap.width).toFloat()
        val scaleY = (sprite.frameEntity.layout.height / drawingBitmap.height).toFloat()
        val maskPath = sprite.frameEntity.maskPath
        if (maskPath != null) {
            canvas.save()
            canvas.concat(frameMatrix)
            canvas.clipPath(maskPath.getPath())
            canvas.scale(scaleX, scaleY)
            canvas.drawBitmap(drawingBitmap, 0f, 0f, paint)
            canvas.restore()
            if (dynamicItem.dynamicIClickArea.isNotEmpty() || hasDynamicText()) {
                frameMatrix.preScale(scaleX, scaleY)
            }
        } else {
            frameMatrix.preScale(scaleX, scaleY)
            canvas.drawBitmap(drawingBitmap, frameMatrix, paint)
        }

        if (dynamicItem.dynamicIClickArea.isNotEmpty()) {
            dynamicItem.dynamicIClickArea[imageKey]?.let { listener ->
                frameMatrix.getValues(clickMatrixValues)
                listener.onResponseArea(
                    imageKey,
                    clickMatrixValues[2].toInt(),
                    clickMatrixValues[5].toInt(),
                    (drawingBitmap.width * clickMatrixValues[0] + clickMatrixValues[2]).toInt(),
                    (drawingBitmap.height * clickMatrixValues[4] + clickMatrixValues[5]).toInt(),
                )
            }
        }
        if (hasDynamicText()) {
            drawTextOnBitmap(canvas, drawingBitmap, sprite, frameMatrix)
        }
    }

    private fun hasDynamicText(): Boolean {
        return dynamicItem.dynamicText.isNotEmpty() ||
            dynamicItem.dynamicBoringLayoutText.isNotEmpty() ||
            dynamicItem.dynamicStaticLayoutText.isNotEmpty()
    }

    private fun drawTextOnBitmap(canvas: Canvas, drawingBitmap: Bitmap, sprite: SVGADrawerSprite, frameMatrix: Matrix) {
        if (drawingBitmap.width <= 0 || drawingBitmap.height <= 0) {
            return
        }
        if (dynamicItem.isTextDirty) {
            this.drawTextCache.clear()
            dynamicItem.isTextDirty = false
        }
        val imageKey = sprite.imageKey ?: return
        var textBitmap: Bitmap? = null
        dynamicItem.dynamicText[imageKey]?.let { drawingText ->
            dynamicItem.dynamicTextPaint[imageKey]?.let { drawingTextPaint ->
                drawTextCache[imageKey]?.let { cached ->
                    textBitmap = cached
                } ?: run {
                    val bitmap = Bitmap.createBitmap(drawingBitmap.width, drawingBitmap.height, Bitmap.Config.ARGB_8888)
                    val drawRect = Rect(0, 0, drawingBitmap.width, drawingBitmap.height)
                    val textCanvas = Canvas(bitmap)
                    drawingTextPaint.isAntiAlias = true
                    val fontMetrics = drawingTextPaint.fontMetrics
                    val top = fontMetrics.top
                    val bottom = fontMetrics.bottom
                    val baseLineY = drawRect.centerY() - top / 2 - bottom / 2
                    textCanvas.drawText(drawingText, drawRect.centerX().toFloat(), baseLineY, drawingTextPaint)
                    drawTextCache[imageKey] = bitmap
                    textBitmap = bitmap
                }
            }
        }

        dynamicItem.dynamicBoringLayoutText[imageKey]?.let { layout ->
            drawTextCache[imageKey]?.let { cached ->
                textBitmap = cached
            } ?: run {
                layout.paint.isAntiAlias = true

                val bitmap = Bitmap.createBitmap(drawingBitmap.width, drawingBitmap.height, Bitmap.Config.ARGB_8888)
                val textCanvas = Canvas(bitmap)
                textCanvas.translate(0f, ((drawingBitmap.height - layout.height) / 2).toFloat())
                layout.draw(textCanvas)
                drawTextCache[imageKey] = bitmap
                textBitmap = bitmap
            }
        }

        dynamicItem.dynamicStaticLayoutText[imageKey]?.let { staticLayout ->
            drawTextCache[imageKey]?.let { cached ->
                textBitmap = cached
            } ?: run {
                staticLayout.paint.isAntiAlias = true
                val lineMax = getStaticLayoutMaxLines(staticLayout)
                val layout = StaticLayout.Builder
                    .obtain(staticLayout.text, 0, staticLayout.text.length, staticLayout.paint, drawingBitmap.width)
                    .setAlignment(staticLayout.alignment)
                    .setMaxLines(lineMax)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()
                val bitmap = Bitmap.createBitmap(drawingBitmap.width, drawingBitmap.height, Bitmap.Config.ARGB_8888)
                val textCanvas = Canvas(bitmap)
                textCanvas.translate(0f, ((drawingBitmap.height - layout.height) / 2).toFloat())
                layout.draw(textCanvas)
                drawTextCache[imageKey] = bitmap
                textBitmap = bitmap
            }
        }
        textBitmap?.let { bitmap ->
            val paint = this.sharedValues.sharedPaint()
            paint.isAntiAlias = videoItem.antiAlias
            paint.alpha = (sprite.frameEntity.alpha * 255).toInt()
            val maskPath = sprite.frameEntity.maskPath
            if (maskPath != null) {
                canvas.save()
                canvas.concat(frameMatrix)
                canvas.clipRect(0, 0, drawingBitmap.width, drawingBitmap.height)
                val bitmapShader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                paint.shader = bitmapShader
                canvas.drawPath(maskPath.getPath(), paint)
                canvas.restore()
            } else {
                paint.isFilterBitmap = videoItem.antiAlias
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

    private fun drawShape(sprite: SVGADrawerSprite, canvas: Canvas) {
        val shapes = sprite.frameEntity.shapes
        if (shapes.isEmpty()) {
            return
        }
        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        val maskPath = sprite.frameEntity.maskPath
        val frameAlpha = (sprite.frameEntity.alpha * 255).toInt()
        val clampedAlpha = frameAlpha.coerceIn(0, 255)
        for (i in 0 until shapes.size) {
            val shape = shapes[i]
            shape.buildPath()
            shape.shapePath?.let { baseShapePath ->
                val styles = shape.styles
                val fillColor = styles?.fill ?: 0x00000000
                val strokeWidth = styles?.strokeWidth ?: 0f
                if (fillColor == 0x00000000 && strokeWidth <= 0f) {
                    return@let
                }
                val paint = this.sharedValues.sharedPaint()
                paint.isAntiAlias = videoItem.antiAlias
                paint.alpha = frameAlpha
                if (fillColor != 0x00000000) {
                    paint.style = Paint.Style.FILL
                    paint.color = fillColor
                    if (clampedAlpha != 255) {
                        paint.alpha = clampedAlpha
                    }
                    canvas.save()
                    canvas.concat(frameMatrix)
                    if (maskPath != null) {
                        canvas.clipPath(maskPath.getPath())
                    }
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
                    val path = this.sharedValues.sharedPath()
                    path.set(baseShapePath)
                    val shapeMatrix = this.sharedValues.sharedMatrix2()
                    shape.transform?.let { transform ->
                        shapeMatrix.postConcat(transform)
                    }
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
                        val path2 = this.sharedValues.sharedPath2()
                        maskPath.buildPath(path2)
                        path2.transform(frameMatrix)
                        canvas.clipPath(path2)
                        canvas.drawPath(path, paint)
                        canvas.restore()
                    } else {
                        canvas.drawPath(path, paint)
                    }
                }
            }
        }
    }

    private val matrixScaleTempValues = FloatArray(16)

    private fun matrixScale(matrix: Matrix): Float {
        matrix.getValues(matrixScaleTempValues)
        if (matrixScaleTempValues[0] == 0f) {
            return 0f
        }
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
        return if (scaleInfo.ratioX) abs(scaleX.toFloat()) else abs(scaleY.toFloat())
    }

    private fun drawDynamic(sprite: SVGADrawerSprite, canvas: Canvas, frameIndex: Int) {
        if (dynamicItem.dynamicDrawer.isEmpty() && dynamicItem.dynamicDrawerSized.isEmpty()) {
            return
        }
        val imageKey = sprite.imageKey ?: return
        dynamicItem.dynamicDrawer[imageKey]?.let {
            val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
            canvas.save()
            canvas.concat(frameMatrix)
            it.invoke(canvas, frameIndex)
            canvas.restore()
        }
        dynamicItem.dynamicDrawerSized[imageKey]?.let {
            val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
            canvas.save()
            canvas.concat(frameMatrix)
            it.invoke(canvas, frameIndex, sprite.frameEntity.layout.width.toInt(), sprite.frameEntity.layout.height.toInt())
            canvas.restore()
        }
    }

    class ShareValues {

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
            sharedPath.reset()
            return sharedPath
        }

        fun sharedPath2(): Path {
            sharedPath2.reset()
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

        fun shareMattePaint(): Paint {
            return shareMattePaint
        }
    }

}
