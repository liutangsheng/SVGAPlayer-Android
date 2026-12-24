package com.opensource.svgaplayer.compose.entities

import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import com.opensource.svgaplayer.compose.proto.ShapeEntity
import org.json.JSONArray
import org.json.JSONObject

internal class SVGAVideoShapeEntity {

    enum class Type {
        SHAPE,
        RECT,
        ELLIPSE,
        KEEP,
    }

    class Styles {
        var fill = 0x00000000
            internal set
        var stroke = 0x00000000
            internal set
        var strokeWidth = 0.0f
            internal set
        var lineCap = "butt"
            internal set
        var lineJoin = "miter"
            internal set
        var miterLimit = 0
            internal set
        var lineDash = FloatArray(0)
            internal set
    }

    var type = Type.SHAPE
        private set

    var args: Map<String, Any>? = null
        private set

    var styles: Styles? = null
        private set

    var transform: Matrix? = null
        private set

    constructor(obj: JSONObject) {
        parseType(obj)
        parseArgs(obj)
        parseStyles(obj)
        parseTransform(obj)
    }

    constructor(obj: ShapeEntity) {
        parseType(obj)
        parseArgs(obj)
        parseStyles(obj)
        parseTransform(obj)
    }

    val isKeep: Boolean
        get() = type == Type.KEEP

    @Volatile
    var shapePath: Path? = null

    @Volatile
    private var cachedShapeBounds: RectF? = null

    private class CachedDash(val scale: Float, val effect: DashPathEffect)

    @Volatile
    private var cachedDash: CachedDash? = null

    private fun parseType(obj: JSONObject) {
        val typeStr = obj.optString("type")
        when {
            typeStr.equals("shape", ignoreCase = true) -> type = Type.SHAPE
            typeStr.equals("rect", ignoreCase = true) -> type = Type.RECT
            typeStr.equals("ellipse", ignoreCase = true) -> type = Type.ELLIPSE
            typeStr.equals("keep", ignoreCase = true) -> type = Type.KEEP
        }
    }

    private fun parseType(obj: ShapeEntity) {
        obj.type?.let { shapeType ->
            type = when (shapeType) {
                ShapeEntity.ShapeType.SHAPE -> Type.SHAPE
                ShapeEntity.ShapeType.RECT -> Type.RECT
                ShapeEntity.ShapeType.ELLIPSE -> Type.ELLIPSE
                ShapeEntity.ShapeType.KEEP -> Type.KEEP
            }
        }
    }

    private fun parseArgs(obj: JSONObject) {
        val args = HashMap<String, Any>()
        obj.optJSONObject("args")?.let { values ->
            values.keys().forEach { key ->
                values.opt(key)?.let { value ->
                    args[key] = value
                }
            }
            this.args = args
        }
    }

    private fun parseArgs(obj: ShapeEntity) {
        val args = HashMap<String, Any>()
        obj.shape?.let { shape ->
            shape.d?.let { args["d"] = it }
        }
        obj.ellipse?.let { ellipse ->
            args["x"] = ellipse.x ?: 0.0f
            args["y"] = ellipse.y ?: 0.0f
            args["radiusX"] = ellipse.radiusX ?: 0.0f
            args["radiusY"] = ellipse.radiusY ?: 0.0f
        }
        obj.rect?.let { rect ->
            args["x"] = rect.x ?: 0.0f
            args["y"] = rect.y ?: 0.0f
            args["width"] = rect.width ?: 0.0f
            args["height"] = rect.height ?: 0.0f
            args["cornerRadius"] = rect.cornerRadius ?: 0.0f
        }
        this.args = args
    }

    private fun checkValueRange(obj: JSONArray): Float {
        return if (
            (obj.optDouble(0) <= 1) &&
            (obj.optDouble(1) <= 1) &&
            (obj.optDouble(2) <= 1)
        ) {
            255f
        } else {
            1f
        }
    }

    private fun checkAlphaValueRange(obj: JSONArray): Float {
        return if (obj.optDouble(3) <= 1) 255f else 1f
    }

    private fun parseStyles(obj: JSONObject) {
        obj.optJSONObject("styles")?.let { stylesObj ->
            val styles = Styles()
            stylesObj.optJSONArray("fill")?.let { fill ->
                if (fill.length() == 4) {
                    val mulValue = checkValueRange(fill)
                    val alphaRangeValue = checkAlphaValueRange(fill)
                    styles.fill = Color.argb(
                        (fill.optDouble(3) * alphaRangeValue).toInt(),
                        (fill.optDouble(0) * mulValue).toInt(),
                        (fill.optDouble(1) * mulValue).toInt(),
                        (fill.optDouble(2) * mulValue).toInt(),
                    )
                }
            }
            stylesObj.optJSONArray("stroke")?.let { stroke ->
                if (stroke.length() == 4) {
                    val mulValue = checkValueRange(stroke)
                    val alphaRangeValue = checkAlphaValueRange(stroke)
                    styles.stroke = Color.argb(
                        (stroke.optDouble(3) * alphaRangeValue).toInt(),
                        (stroke.optDouble(0) * mulValue).toInt(),
                        (stroke.optDouble(1) * mulValue).toInt(),
                        (stroke.optDouble(2) * mulValue).toInt(),
                    )
                }
            }
            styles.strokeWidth = stylesObj.optDouble("strokeWidth", 0.0).toFloat()
            styles.lineCap = stylesObj.optString("lineCap", "butt")
            styles.lineJoin = stylesObj.optString("lineJoin", "miter")
            styles.miterLimit = stylesObj.optInt("miterLimit", 0)
            stylesObj.optJSONArray("lineDash")?.let { lineDash ->
                styles.lineDash = FloatArray(lineDash.length())
                for (i in 0 until lineDash.length()) {
                    styles.lineDash[i] = lineDash.optDouble(i, 0.0).toFloat()
                }
            }
            this.styles = styles
        }
    }

    private fun checkValueRange(color: ShapeEntity.ShapeStyle.RGBAColor): Float {
        return if (
            ((color.r ?: 0f) <= 1) &&
            ((color.g ?: 0f) <= 1) &&
            ((color.b ?: 0f) <= 1)
        ) {
            255f
        } else {
            1f
        }
    }

    private fun checkAlphaValueRange(color: ShapeEntity.ShapeStyle.RGBAColor): Float {
        return if ((color.a ?: 0f) <= 1f) 255f else 1f
    }

    private fun parseStyles(obj: ShapeEntity) {
        obj.styles?.let { shapeStyles ->
            val styles = Styles()
            shapeStyles.fill?.let { fill ->
                val mulValue = checkValueRange(fill)
                val alphaRangeValue = checkAlphaValueRange(fill)
                styles.fill = Color.argb(
                    ((fill.a ?: 0f) * alphaRangeValue).toInt(),
                    ((fill.r ?: 0f) * mulValue).toInt(),
                    ((fill.g ?: 0f) * mulValue).toInt(),
                    ((fill.b ?: 0f) * mulValue).toInt(),
                )
            }
            shapeStyles.stroke?.let { stroke ->
                val mulValue = checkValueRange(stroke)
                val alphaRangeValue = checkAlphaValueRange(stroke)
                styles.stroke = Color.argb(
                    ((stroke.a ?: 0f) * alphaRangeValue).toInt(),
                    ((stroke.r ?: 0f) * mulValue).toInt(),
                    ((stroke.g ?: 0f) * mulValue).toInt(),
                    ((stroke.b ?: 0f) * mulValue).toInt(),
                )
            }
            styles.strokeWidth = shapeStyles.strokeWidth ?: 0.0f
            shapeStyles.lineCap?.let { lineCap ->
                when (lineCap) {
                    ShapeEntity.ShapeStyle.LineCap.LineCap_BUTT -> styles.lineCap = "butt"
                    ShapeEntity.ShapeStyle.LineCap.LineCap_ROUND -> styles.lineCap = "round"
                    ShapeEntity.ShapeStyle.LineCap.LineCap_SQUARE -> styles.lineCap = "square"
                }
            }
            shapeStyles.lineJoin?.let { lineJoin ->
                when (lineJoin) {
                    ShapeEntity.ShapeStyle.LineJoin.LineJoin_BEVEL -> styles.lineJoin = "bevel"
                    ShapeEntity.ShapeStyle.LineJoin.LineJoin_MITER -> styles.lineJoin = "miter"
                    ShapeEntity.ShapeStyle.LineJoin.LineJoin_ROUND -> styles.lineJoin = "round"
                }
            }
            styles.miterLimit = (shapeStyles.miterLimit ?: 0.0f).toInt()
            styles.lineDash = FloatArray(3)
            shapeStyles.lineDashI?.let { styles.lineDash[0] = it }
            shapeStyles.lineDashII?.let { styles.lineDash[1] = it }
            shapeStyles.lineDashIII?.let { styles.lineDash[2] = it }
            this.styles = styles
        }
    }

    private fun parseTransform(obj: JSONObject) {
        obj.optJSONObject("transform")?.let { t ->
            val matrix = Matrix()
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
            matrix.setValues(arr)
            this.transform = matrix
        }
    }

    private fun parseTransform(obj: ShapeEntity) {
        obj.transform?.let { t ->
            val matrix = Matrix()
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
            matrix.setValues(arr)
            this.transform = matrix
        }
    }

    fun buildPath() {
        if (this.shapePath != null) return
        val builtPath = Path()
        if (this.type == Type.SHAPE) {
            (this.args?.get("d") as? String)?.let {
                SVGAPathEntity(it).buildPath(builtPath)
            }
        } else if (this.type == Type.ELLIPSE) {
            val xv = (this.args?.get("x") as? Number) ?: return
            val yv = (this.args?.get("y") as? Number) ?: return
            val rxv = (this.args?.get("radiusX") as? Number) ?: return
            val ryv = (this.args?.get("radiusY") as? Number) ?: return
            val x = xv.toFloat()
            val y = yv.toFloat()
            val rx = rxv.toFloat()
            val ry = ryv.toFloat()
            builtPath.addOval(x - rx, y - ry, x + rx, y + ry, Path.Direction.CW)
        } else if (this.type == Type.RECT) {
            val xv = (this.args?.get("x") as? Number) ?: return
            val yv = (this.args?.get("y") as? Number) ?: return
            val wv = (this.args?.get("width") as? Number) ?: return
            val hv = (this.args?.get("height") as? Number) ?: return
            val crv = (this.args?.get("cornerRadius") as? Number) ?: return
            val x = xv.toFloat()
            val y = yv.toFloat()
            val width = wv.toFloat()
            val height = hv.toFloat()
            val cornerRadius = crv.toFloat()
            if (cornerRadius <= 0f) {
                builtPath.addRect(x, y, x + width, y + height, Path.Direction.CW)
            } else {
                builtPath.addRoundRect(x, y, x + width, y + height, cornerRadius, cornerRadius, Path.Direction.CW)
            }
        }
        this.shapePath = builtPath
    }

    internal fun getShapeBounds(): RectF? {
        cachedShapeBounds?.let { return it }
        buildPath()
        val path = shapePath ?: return null
        val bounds = RectF()
        path.computeBounds(bounds, true)
        cachedShapeBounds = bounds
        return bounds
    }

    internal fun getDashPathEffect(scale: Float): DashPathEffect? {
        if ((scale <= 0f) || !scale.isFinite()) return null
        val lineDash = styles?.lineDash ?: return null
        if ((lineDash.size != 3) || ((lineDash[0] <= 0f) && (lineDash[1] <= 0f))) return null
        val cached = cachedDash
        if ((cached != null) && (cached.scale == scale)) {
            return cached.effect
        }
        val dash = DashPathEffect(
            floatArrayOf(
                (if (lineDash[0] < 1.0f) 1.0f else lineDash[0]) * scale,
                (if (lineDash[1] < 0.1f) 0.1f else lineDash[1]) * scale,
            ),
            lineDash[2] * scale,
        )
        cachedDash = CachedDash(scale, dash)
        return dash
    }
}
