package com.opensource.svgaplayer.drawer

import android.graphics.Canvas
import android.widget.ImageView
import com.opensource.svgaplayer.SVGAVideoEntity
import com.opensource.svgaplayer.entities.SVGAVideoSpriteFrameEntity
import com.opensource.svgaplayer.utils.Pools
import com.opensource.svgaplayer.utils.SVGAScaleInfo
import kotlin.math.max

/**
 * Created by cuiminghui on 2017/3/29.
 */

internal open class SGVADrawer(val videoItem: SVGAVideoEntity) {

    val scaleInfo = SVGAScaleInfo()

    private val spritePool = Pools.SimplePool<SVGADrawerSprite>(max(1, videoItem.spriteList.size))
    private val frameSprites = ArrayList<SVGADrawerSprite>(max(1, videoItem.spriteList.size))

    class SVGADrawerSprite(
        matteKey: String? = null,
        imageKey: String? = null,
        bitmapKey: String? = null,
        isMatte: Boolean = false,
        frameEntity: SVGAVideoSpriteFrameEntity? = null,
    ) {
        var matteKey: String? = matteKey
            internal set
        var imageKey: String? = imageKey
            internal set
        var bitmapKey: String? = bitmapKey
            internal set
        var isMatte: Boolean = isMatte
            internal set
        private var rawFrameEntity: SVGAVideoSpriteFrameEntity? = frameEntity
        val frameEntity get() = rawFrameEntity!!

        internal fun reset(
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

    internal fun requestFrameSprites(frameIndex: Int): List<SVGADrawerSprite> {
        frameSprites.clear()
        val spriteList = videoItem.spriteList
        if (frameIndex < 0) {
            return frameSprites
        }
        for (i in 0 until spriteList.size) {
            val sprite = spriteList[i]
            if ((frameIndex < sprite.frames.size) && (sprite.imageKey != null)) {
                val frame = sprite.frames[frameIndex]
                if (!sprite.isMatte && frame.alpha <= 0.0) {
                    continue
                }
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

    internal fun releaseFrameSprites(sprites: List<SVGADrawerSprite>) {
        for (i in 0 until sprites.size) {
            spritePool.release(sprites[i])
        }
        if (sprites === frameSprites) {
            frameSprites.clear()
        }
    }

    open fun drawFrame(canvas: Canvas, frameIndex: Int, scaleType: ImageView.ScaleType) {
        scaleInfo.performScaleType(canvas.width.toFloat(), canvas.height.toFloat(), videoItem.videoSize.width.toFloat(), videoItem.videoSize.height.toFloat(), scaleType)
    }

}
