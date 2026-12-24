package com.opensource.svgaplayer.compose.entities

import android.graphics.Matrix
import com.opensource.svgaplayer.compose.proto.FrameEntity
import com.opensource.svgaplayer.compose.utils.SVGARect
import org.json.JSONObject

internal class SVGAVideoSpriteFrameEntity {

    var alpha: Double
    var layout = SVGARect(0.0, 0.0, 0.0, 0.0)
    var transform = Matrix()
    var maskPath: SVGAPathEntity? = null
    var shapes: List<SVGAVideoShapeEntity> = listOf()

    internal constructor(obj: JSONObject, clipPathCache: MutableMap<String, SVGAPathEntity>? = null) {
        this.alpha = obj.optDouble("alpha", 0.0)
        obj.optJSONObject("layout")?.let { layoutObj ->
            layout = SVGARect(
                layoutObj.optDouble("x", 0.0),
                layoutObj.optDouble("y", 0.0),
                layoutObj.optDouble("width", 0.0),
                layoutObj.optDouble("height", 0.0),
            )
        }
        obj.optJSONObject("transform")?.let { t ->
            val arr = FloatArray(9)
            arr[0] = t.optDouble("a", 1.0).toFloat()
            arr[1] = t.optDouble("c", 0.0).toFloat()
            arr[2] = t.optDouble("tx", 0.0).toFloat()
            arr[3] = t.optDouble("b", 0.0).toFloat()
            arr[4] = t.optDouble("d", 1.0).toFloat()
            arr[5] = t.optDouble("ty", 0.0).toFloat()
            arr[6] = 0.0f
            arr[7] = 0.0f
            arr[8] = 1.0f
            transform.setValues(arr)
        }
        val clipPath = obj.optString("clipPath")
        if (clipPath.isNotEmpty()) {
            maskPath = clipPathCache?.getOrPut(clipPath) { SVGAPathEntity(clipPath) } ?: SVGAPathEntity(clipPath)
        }
        obj.optJSONArray("shapes")?.let { shapesArray ->
            val mutableList = ArrayList<SVGAVideoShapeEntity>(shapesArray.length())
            for (i in 0 until shapesArray.length()) {
                shapesArray.optJSONObject(i)?.let { shapeObj ->
                    mutableList.add(SVGAVideoShapeEntity(shapeObj))
                }
            }
            shapes = mutableList
        }
    }

    internal constructor(obj: FrameEntity, clipPathCache: MutableMap<String, SVGAPathEntity>? = null) {
        this.alpha = (obj.alpha ?: 0.0f).toDouble()
        obj.layout?.let { l ->
            this.layout = SVGARect(
                (l.x ?: 0.0f).toDouble(),
                (l.y ?: 0.0f).toDouble(),
                (l.width ?: 0.0f).toDouble(),
                (l.height ?: 0.0f).toDouble(),
            )
        }
        obj.transform?.let { t ->
            val arr = FloatArray(9)
            arr[0] = t.a ?: 1.0f
            arr[1] = t.c ?: 0.0f
            arr[2] = t.tx ?: 0.0f
            arr[3] = t.b ?: 0.0f
            arr[4] = t.d ?: 1.0f
            arr[5] = t.ty ?: 0.0f
            arr[6] = 0.0f
            arr[7] = 0.0f
            arr[8] = 1.0f
            transform.setValues(arr)
        }
        obj.clipPath?.takeIf { it.isNotEmpty() }?.let { d ->
            maskPath = clipPathCache?.getOrPut(d) { SVGAPathEntity(d) } ?: SVGAPathEntity(d)
        }
        this.shapes = obj.shapes.map { SVGAVideoShapeEntity(it) }
    }
}
