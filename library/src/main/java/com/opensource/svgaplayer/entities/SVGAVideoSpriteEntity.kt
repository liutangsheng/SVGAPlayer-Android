package com.opensource.svgaplayer.entities

import com.opensource.svgaplayer.proto.SpriteEntity
import org.json.JSONObject

/**
 * Created by cuiminghui on 2016/10/17.
 */
internal class SVGAVideoSpriteEntity {

    val imageKey: String?

    val matteKey: String?

    val isMatte: Boolean

    val bitmapKey: String?

    val frames: List<SVGAVideoSpriteFrameEntity>

    internal constructor(obj: JSONObject, clipPathCache: MutableMap<String, SVGAPathEntity> = HashMap()) {
        this.imageKey = obj.optString("imageKey")
        this.matteKey = obj.optString("matteKey")
        this.isMatte = this.imageKey?.endsWith(".matte") == true
        this.bitmapKey = this.imageKey?.let { key ->
            if (this.isMatte) key.substring(0, key.length - 6) else key
        }
        val mutableFrames: MutableList<SVGAVideoSpriteFrameEntity> = mutableListOf()
        obj.optJSONArray("frames")?.let {
            var lastFrame: SVGAVideoSpriteFrameEntity? = null
            for (i in 0 until it.length()) {
                it.optJSONObject(i)?.let { frameObj ->
                    val frameItem = SVGAVideoSpriteFrameEntity(frameObj, clipPathCache)
                    if (frameItem.shapes.isNotEmpty()) {
                        frameItem.shapes.first().let { shape ->
                            if (shape.isKeep && (lastFrame != null)) {
                                frameItem.shapes = lastFrame!!.shapes
                            }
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
        frames = obj.frames?.map {
            val frameItem = SVGAVideoSpriteFrameEntity(it, clipPathCache)
            if (frameItem.shapes.isNotEmpty()) {
                frameItem.shapes.first().let { shape ->
                    if (shape.isKeep) {
                        lastFrame?.let { prev ->
                            frameItem.shapes = prev.shapes
                        }
                    }
                }
            }
            lastFrame = frameItem
            return@map frameItem
        } ?: listOf()
    }

}
