package com.opensource.svgaplayer

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.widget.ImageView
import com.opensource.svgaplayer.drawer.SVGACanvasDrawer

class SVGADrawable(val videoItem: SVGAVideoEntity, val dynamicItem: SVGADynamicEntity): Drawable() {

    constructor(videoItem: SVGAVideoEntity): this(videoItem, SVGADynamicEntity())

    var cleared = true
        internal set (value) {
            if (field == value) {
                return
            }
            field = value
            invalidateSelf()
        }

    var currentFrame = 0
        internal set (value) {
            if (field == value) {
                return
            }
            field = value
            invalidateSelf()
        }

    var scaleType: ImageView.ScaleType = ImageView.ScaleType.MATRIX

    private val drawer = SVGACanvasDrawer(videoItem, dynamicItem)

    override fun draw(canvas: Canvas) {
        if (cleared) {
            return
        }
        drawer.drawFrame(canvas, currentFrame, scaleType)
    }

    override fun setAlpha(alpha: Int) {

    }

    @Deprecated(
        "Deprecated in Java",
        ReplaceWith("PixelFormat.TRANSPARENT", "android.graphics.PixelFormat"),
    )
    override fun getOpacity(): Int {
        return PixelFormat.TRANSPARENT
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {

    }

    fun resume() {
        val audios = videoItem.audioList
        if (audios.isEmpty()) return
        val pool = videoItem.soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (pool == null) && SVGASoundManager.isInit()
            audios.forEach { audio ->
                audio.playID?.let {
                    if (useSoundManager) {
                        SVGASoundManager.resume(it)
                    } else {
                        pool?.resume(it)
                    }
                }
            }
        }
    }

    fun pause() {
        val audios = videoItem.audioList
        if (audios.isEmpty()) return
        val pool = videoItem.soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (pool == null) && SVGASoundManager.isInit()
            audios.forEach { audio ->
                audio.playID?.let {
                    if (useSoundManager) {
                        SVGASoundManager.pause(it)
                    } else {
                        pool?.pause(it)
                    }
                }
            }
        }
    }

    fun stop() {
        videoItem.audioGeneration.incrementAndGet()
        val audios = videoItem.audioList
        if (audios.isEmpty()) return
        val pool = videoItem.soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (pool == null) && SVGASoundManager.isInit()
            audios.forEach { audio ->
                audio.playID?.let {
                    if (useSoundManager) {
                        SVGASoundManager.stop(it)
                    } else {
                        pool?.stop(it)
                    }
                    audio.playID = null
                }
            }
        }
    }

    fun clear() {
        videoItem.clear()
    }
}