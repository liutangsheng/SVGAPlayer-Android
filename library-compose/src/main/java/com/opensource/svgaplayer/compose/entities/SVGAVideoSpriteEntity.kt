package com.opensource.svgaplayer.compose.entities

import com.opensource.svgaplayer.compose.proto.SpriteEntity
import org.json.JSONObject

internal class SVGAVideoSpriteEntity {

    val imageKey: String?
    val matteKey: String?
    val isMatte: Boolean
    val bitmapKey: String?
    val frames: List<SVGAVideoSpriteFrameEntity>

    internal constructor(
        imageKey: String?,
        matteKey: String?,
        frames: List<SVGAVideoSpriteFrameEntity>,
    ) {
        this.imageKey = imageKey
        this.matteKey = matteKey
        this.isMatte = imageKey?.endsWith(".matte") == true
        this.bitmapKey = imageKey?.let { key ->
            if (this.isMatte) key.substring(0, key.length - 6) else key
        }
        this.frames = frames
    }

    internal constructor(obj: JSONObject, clipPathCache: MutableMap<String, SVGAPathEntity> = HashMap()) {
        this.imageKey = obj.optString("imageKey")
        this.matteKey = obj.optString("matteKey")
        this.isMatte = this.imageKey?.endsWith(".matte") == true
        this.bitmapKey = this.imageKey?.let { key ->
            if (this.isMatte) key.substring(0, key.length - 6) else key
        }
        val mutableFrames = mutableListOf<SVGAVideoSpriteFrameEntity>()
        obj.optJSONArray("frames")?.let { framesArray ->
            var lastFrame: SVGAVideoSpriteFrameEntity? = null
            for (i in 0 until framesArray.length()) {
                framesArray.optJSONObject(i)?.let { frameObj ->
                    val frameItem = SVGAVideoSpriteFrameEntity(frameObj, clipPathCache)
                    if (frameItem.shapes.isNotEmpty()) {
                        val first = frameItem.shapes.first()
                        if (first.isKeep && (lastFrame != null)) {
                            frameItem.shapes = lastFrame.shapes
                        }
                    }
                    lastFrame = frameItem
                    mutableFrames.add(frameItem)
                }
            }
        }
        frames = mutableFrames.toList()
    }

    internal constructor(obj: SpriteEntity, clipPathCache: MutableMap<String, SVGAPathEntity> = HashMap()) {
        this.imageKey = obj.imageKey
        this.matteKey = obj.matteKey
        this.isMatte = this.imageKey?.endsWith(".matte") == true
        this.bitmapKey = this.imageKey?.let { key ->
            if (this.isMatte) key.substring(0, key.length - 6) else key
        }
        var lastFrame: SVGAVideoSpriteFrameEntity? = null
        frames = obj.frames?.map { frame ->
            val frameItem = SVGAVideoSpriteFrameEntity(frame, clipPathCache)
            if (frameItem.shapes.isNotEmpty()) {
                val first = frameItem.shapes.first()
                if (first.isKeep) {
                    lastFrame?.let { prev ->
                        frameItem.shapes = prev.shapes
                    }
                }
            }
            lastFrame = frameItem
            frameItem
        } ?: listOf()
    }
}
