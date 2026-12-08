package com.opensource.svgaplayer.drawer

import android.graphics.*
import android.text.StaticLayout
import android.text.TextUtils
import android.widget.ImageView
import com.opensource.svgaplayer.SVGADynamicEntity
import com.opensource.svgaplayer.SVGASoundManager
import com.opensource.svgaplayer.SVGAVideoEntity
import com.opensource.svgaplayer.entities.SVGAVideoShapeEntity
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Created by cuiminghui on 2017/3/29.
 */

internal class SVGACanvasDrawer(videoItem: SVGAVideoEntity, val dynamicItem: SVGADynamicEntity) : SGVADrawer(videoItem) {

    private val sharedValues = ShareValues()
    private val drawTextCache: HashMap<String, Bitmap> = hashMapOf()
    private val pathCache = PathCache()
    private val matteSprites = HashMap<String, SVGADrawerSprite>()
    private val clickMatrixValues = FloatArray(9)

    private var beginIndexList: BooleanArray? = null
    private var endIndexList: BooleanArray? = null

    override fun drawFrame(canvas: Canvas, frameIndex: Int, scaleType: ImageView.ScaleType) {
        super.drawFrame(canvas, frameIndex, scaleType)
        playAudio(frameIndex)
        this.pathCache.onSizeChanged(canvas)
        val sprites = requestFrameSprites(frameIndex)
        if (sprites.isEmpty()) return
        matteSprites.clear()
        var saveID = -1
        beginIndexList = null
        endIndexList = null

        var hasMatteLayer = false
        sprites[0].imageKey?.let {
            if (it.endsWith(".matte")) {
                hasMatteLayer = true
            }
        }
        sprites.forEachIndexed { index, svgaDrawerSprite ->

            // Save matte sprite
            svgaDrawerSprite.imageKey?.let {
                if (!hasMatteLayer) {
                    // Normal sprite
                    drawSprite(svgaDrawerSprite, canvas, frameIndex)
                    return@forEachIndexed
                }
                // Cache matte sprite
                if (it.endsWith(".matte")) {
                    matteSprites[it] = svgaDrawerSprite
                    return@forEachIndexed
                }
            }
            // Is matte begin
            if (isMatteBegin(index, sprites)) {
                saveID = canvas.saveLayer(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat(), null)
            }
            // Normal matte
            drawSprite(svgaDrawerSprite, canvas, frameIndex)

            // Is matte end
            if (isMatteEnd(index, sprites)) {
                matteSprites[svgaDrawerSprite.matteKey]?.let {
                    drawSprite(it, this.sharedValues.shareMatteCanvas(canvas.width, canvas.height), frameIndex)
                    canvas.drawBitmap(this.sharedValues.sharedMatteBitmap(), 0f, 0f, this.sharedValues.shareMattePaint())
                    if (saveID != -1) {
                        canvas.restoreToCount(saveID)
                    } else {
                        canvas.restore()
                    }
                    return@forEachIndexed
                }
            }
        }
        releaseFrameSprites(sprites)
    }

    private fun isMatteBegin(spriteIndex: Int, sprites: List<SVGADrawerSprite>): Boolean {
        if (beginIndexList == null) {
            val boolArray = BooleanArray(sprites.size)
            sprites.forEachIndexed { index, svgaDrawerSprite ->
                svgaDrawerSprite.imageKey?.let {
                    if (it.endsWith(".matte")) {
                        return@forEachIndexed
                    }
                }
                svgaDrawerSprite.matteKey?.let {
                    if (it.isNotEmpty() && index > 0) {
                        val lastSprite = sprites[index - 1]
                        if (lastSprite.matteKey.isNullOrEmpty() || lastSprite.matteKey != svgaDrawerSprite.matteKey) {
                            boolArray[index] = true
                        }
                    }
                }
            }
            beginIndexList = boolArray
        }
        return beginIndexList?.get(spriteIndex) ?: false
    }

    private fun isMatteEnd(spriteIndex: Int, sprites: List<SVGADrawerSprite>): Boolean {
        if (endIndexList == null) {
            val boolArray = BooleanArray(sprites.size)
            sprites.forEachIndexed { index, svgaDrawerSprite ->
                svgaDrawerSprite.imageKey?.let {
                    if (it.endsWith(".matte")) {
                        return@forEachIndexed
                    }
                }
                svgaDrawerSprite.matteKey?.let {
                    if (it.isNotEmpty()) {
                        if (index == sprites.size - 1) {
                            boolArray[index] = true
                        } else {
                            val nextSprite = sprites[index + 1]
                            if (nextSprite.matteKey.isNullOrEmpty() || nextSprite.matteKey != svgaDrawerSprite.matteKey) {
                                boolArray[index] = true
                            }
                        }
                    }
                }
            }
            endIndexList = boolArray
        }
        return endIndexList?.get(spriteIndex) ?: false
    }

    private fun playAudio(frameIndex: Int) {
        this.videoItem.audioList.forEach { audio ->
            if (audio.startFrame == frameIndex) {
                if (SVGASoundManager.isInit()) {
                    audio.soundID?.let { soundID ->
                        audio.playID = SVGASoundManager.play(soundID)
                    }
                } else {
                    this.videoItem.soundPool?.let { soundPool ->
                        audio.soundID?.let { soundID ->
                            audio.playID = soundPool.play(soundID, 1.0f, 1.0f, 1, 0, 1.0f)
                        }
                    }
                }
            }
            if (audio.endFrame <= frameIndex) {
                audio.playID?.let {
                    if (SVGASoundManager.isInit()) {
                        SVGASoundManager.stop(it)
                    } else {
                        this.videoItem.soundPool?.stop(it)
                    }
                }
                audio.playID = null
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
        if (dynamicItem.dynamicHidden[imageKey] == true) {
            return
        }
        val bitmapKey = if (imageKey.endsWith(".matte")) imageKey.substring(0, imageKey.length - 6) else imageKey
        val drawingBitmap = (dynamicItem.dynamicImage[bitmapKey] ?: videoItem.imageMap[bitmapKey])
                ?: return
        if (drawingBitmap.isRecycled || drawingBitmap.width <= 0 || drawingBitmap.height <= 0) {
            return
        }
        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        val paint = this.sharedValues.sharedPaint()
        paint.isAntiAlias = videoItem.antiAlias
        paint.isFilterBitmap = videoItem.antiAlias
        paint.alpha = (sprite.frameEntity.alpha * 255).toInt()
        if (sprite.frameEntity.maskPath != null) {
            val maskPath = sprite.frameEntity.maskPath ?: return
            canvas.save()
            val path = this.sharedValues.sharedPath()
            maskPath.buildPath(path)
            path.transform(frameMatrix)
            canvas.clipPath(path)
            frameMatrix.preScale(
                (sprite.frameEntity.layout.width / drawingBitmap.width).toFloat(),
                (sprite.frameEntity.layout.height / drawingBitmap.height).toFloat()
            )
            canvas.drawBitmap(drawingBitmap, frameMatrix, paint)
            canvas.restore()
        } else {
            frameMatrix.preScale(
                (sprite.frameEntity.layout.width / drawingBitmap.width).toFloat(),
                (sprite.frameEntity.layout.height / drawingBitmap.height).toFloat()
            )
            canvas.drawBitmap(drawingBitmap, frameMatrix, paint)
        }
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
        drawTextOnBitmap(canvas, drawingBitmap, sprite, frameMatrix)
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
                val lineMax = try {
                    val field = StaticLayout::class.java.getDeclaredField("mMaximumVisibleLineCount")
                    field.isAccessible = true
                    field.getInt(staticLayout)
                } catch (_: Exception) {
                    Int.MAX_VALUE
                }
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
            if (sprite.frameEntity.maskPath != null) {
                val maskPath = sprite.frameEntity.maskPath ?: return@let
                canvas.save()
                canvas.concat(frameMatrix)
                canvas.clipRect(0, 0, drawingBitmap.width, drawingBitmap.height)
                val bitmapShader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                paint.shader = bitmapShader
                val path = this.sharedValues.sharedPath()
                maskPath.buildPath(path)
                canvas.drawPath(path, paint)
                canvas.restore()
            } else {
                paint.isFilterBitmap = videoItem.antiAlias
                canvas.drawBitmap(bitmap, frameMatrix, paint)
            }
        }
    }

    private fun drawShape(sprite: SVGADrawerSprite, canvas: Canvas) {
        val frameMatrix = shareFrameMatrix(sprite.frameEntity.transform)
        sprite.frameEntity.shapes.forEach { shape ->
            shape.buildPath()
            shape.shapePath?.let {
                val paint = this.sharedValues.sharedPaint()
                paint.isAntiAlias = videoItem.antiAlias
                paint.alpha = (sprite.frameEntity.alpha * 255).toInt()
                val path = this.sharedValues.sharedPath()
                path.addPath(this.pathCache.buildPath(shape))
                val shapeMatrix = this.sharedValues.sharedMatrix2()
                shape.transform?.let { transform ->
                    shapeMatrix.postConcat(transform)
                }
                shapeMatrix.postConcat(frameMatrix)
                path.transform(shapeMatrix)
                shape.styles?.fill?.let { fillColor ->
                    if (fillColor != 0x00000000) {
                        paint.style = Paint.Style.FILL
                        paint.color = fillColor
                        val alpha = (sprite.frameEntity.alpha * 255).toInt().coerceIn(0, 255)
                        if (alpha != 255) {
                            paint.alpha = alpha
                        }
                        if (sprite.frameEntity.maskPath !== null) canvas.save()
                        sprite.frameEntity.maskPath?.let { maskPath ->
                            val path2 = this.sharedValues.sharedPath2()
                            maskPath.buildPath(path2)
                            path2.transform(frameMatrix)
                            canvas.clipPath(path2)
                        }
                        canvas.drawPath(path, paint)
                        if (sprite.frameEntity.maskPath !== null) canvas.restore()
                    }
                }
                shape.styles?.strokeWidth?.let { strokeWidth ->
                    if (strokeWidth > 0) {
                        paint.alpha = (sprite.frameEntity.alpha * 255).toInt()
                        paint.style = Paint.Style.STROKE
                        shape.styles?.stroke?.let { strokeColor ->
                            paint.color = strokeColor
                            val alpha = (sprite.frameEntity.alpha * 255).toInt().coerceIn(0, 255)
                            if (alpha != 255) {
                                paint.alpha = alpha
                            }
                        }
                        val scale = matrixScale(frameMatrix)
                        paint.strokeWidth = strokeWidth * scale
                        shape.styles?.lineCap?.let { lineCap ->
                            when {
                                lineCap.equals("butt", ignoreCase = true) -> paint.strokeCap = Paint.Cap.BUTT
                                lineCap.equals("round", ignoreCase = true) -> paint.strokeCap = Paint.Cap.ROUND
                                lineCap.equals("square", ignoreCase = true) -> paint.strokeCap = Paint.Cap.SQUARE
                            }
                        }
                        shape.styles?.lineJoin?.let { lineJoin ->
                            when {
                                lineJoin.equals("miter", ignoreCase = true) -> paint.strokeJoin = Paint.Join.MITER
                                lineJoin.equals("round", ignoreCase = true) -> paint.strokeJoin = Paint.Join.ROUND
                                lineJoin.equals("bevel", ignoreCase = true) -> paint.strokeJoin = Paint.Join.BEVEL
                            }
                        }
                        shape.styles?.miterLimit?.let { miterLimit ->
                            paint.strokeMiter = miterLimit.toFloat() * scale
                        }
                        shape.styles?.lineDash?.let { lineDash ->
                            if (lineDash.size == 3 && (lineDash[0] > 0 || lineDash[1] > 0)) {
                                paint.pathEffect = DashPathEffect(
                                    floatArrayOf(
                                        (if (lineDash[0] < 1.0f) 1.0f else lineDash[0]) * scale,
                                        (if (lineDash[1] < 0.1f) 0.1f else lineDash[1]) * scale
                                    ),
                                    lineDash[2] * scale
                                )
                            }
                        }
                        if (sprite.frameEntity.maskPath !== null) canvas.save()
                        sprite.frameEntity.maskPath?.let { maskPath ->
                            val path2 = this.sharedValues.sharedPath2()
                            maskPath.buildPath(path2)
                            path2.transform(frameMatrix)
                            canvas.clipPath(path2)
                        }
                        canvas.drawPath(path, paint)
                        if (sprite.frameEntity.maskPath !== null) canvas.restore()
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
        private var shareMatteCanvas: Canvas? = null
        private var sharedMatteBitmap: Bitmap? = null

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

        fun sharedMatteBitmap(): Bitmap {
            return sharedMatteBitmap as Bitmap
        }

        fun shareMatteCanvas(width: Int, height: Int): Canvas {
            val targetWidth = width.coerceAtLeast(1)
            val targetHeight = height.coerceAtLeast(1)
            val existing = sharedMatteBitmap
            if (existing == null || existing.isRecycled || existing.width != targetWidth || existing.height != targetHeight) {
                existing?.recycle()
                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ALPHA_8)
                sharedMatteBitmap = bitmap
                shareMatteCanvas = Canvas(bitmap)
            }
            val matteCanvas = shareMatteCanvas!!
            matteCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            return matteCanvas
        }
    }

    class PathCache {

        private var canvasWidth: Int = 0
        private var canvasHeight: Int = 0
        private val cache = HashMap<SVGAVideoShapeEntity, Path>()

        fun onSizeChanged(canvas: Canvas) {
            if (this.canvasWidth != canvas.width || this.canvasHeight != canvas.height) {
                this.cache.clear()
            }
            this.canvasWidth = canvas.width
            this.canvasHeight = canvas.height
        }

        fun buildPath(shape: SVGAVideoShapeEntity): Path {
            if (!this.cache.containsKey(shape)) {
                val path = Path()
                shape.shapePath?.let { path.set(it) }
                this.cache[shape] = path
            }
            return this.cache[shape]!!
        }

    }

}
