package com.opensource.svgaplayer.compose.entities

import android.graphics.Path
import java.util.StringTokenizer

private val VALID_METHODS: Set<String> = setOf(
    "M", "L", "H", "V", "C", "S", "Q", "R", "A", "Z",
    "m", "l", "h", "v", "c", "s", "q", "r", "a", "z",
)

class SVGAPathEntity(originValue: String) {

    private val replacedValue: String =
        if (originValue.contains(",")) originValue.replace(",", " ") else originValue

    @Volatile
    private var cachedPath: Path? = null

    fun buildPath(toPath: Path) {
        toPath.set(getPath())
    }

    internal fun getPath(): Path {
        cachedPath?.let { return it }
        val builtPath = Path()
        val segments = StringTokenizer(this.replacedValue, "MLHVCSQRAZmlhvcsqraz", true)
        var currentMethod = ""
        var lastX = 0f
        var lastY = 0f
        var startX = 0f
        var startY = 0f
        while (segments.hasMoreTokens()) {
            val segment = segments.nextToken()
            if (segment.isEmpty()) continue
            if (VALID_METHODS.contains(segment)) {
                currentMethod = segment
                if ((currentMethod == "Z") || (currentMethod == "z")) {
                    builtPath.close()
                    lastX = startX
                    lastY = startY
                }
            } else {
                var x0 = 0.0f
                var y0 = 0.0f
                var x1 = 0.0f
                var y1 = 0.0f
                var x2 = 0.0f
                var y2 = 0.0f
                try {
                    val args = StringTokenizer(segment, " ")
                    var index = 0
                    while (args.hasMoreTokens()) {
                        val s = args.nextToken()
                        if (s.isEmpty()) continue
                        when (index) {
                            0 -> x0 = s.toFloat()
                            1 -> y0 = s.toFloat()
                            2 -> x1 = s.toFloat()
                            3 -> y1 = s.toFloat()
                            4 -> x2 = s.toFloat()
                            5 -> y2 = s.toFloat()
                        }
                        index++
                    }
                } catch (_: Exception) {
                }
                when (currentMethod) {
                    "M" -> {
                        builtPath.moveTo(x0, y0)
                        lastX = x0
                        lastY = y0
                        startX = x0
                        startY = y0
                    }
                    "m" -> {
                        builtPath.rMoveTo(x0, y0)
                        lastX += x0
                        lastY += y0
                        startX = lastX
                        startY = lastY
                    }
                    "L" -> {
                        builtPath.lineTo(x0, y0)
                        lastX = x0
                        lastY = y0
                    }
                    "l" -> {
                        builtPath.rLineTo(x0, y0)
                        lastX += x0
                        lastY += y0
                    }
                    "C" -> {
                        if ((x0 == lastX) && (y0 == lastY) && (x1 == x2) && (y1 == y2)) {
                            builtPath.lineTo(x2, y2)
                        } else {
                            builtPath.cubicTo(x0, y0, x1, y1, x2, y2)
                        }
                        lastX = x2
                        lastY = y2
                    }
                    "c" -> {
                        if ((x0 == 0f) && (y0 == 0f) && (x1 == x2) && (y1 == y2)) {
                            builtPath.rLineTo(x2, y2)
                        } else {
                            builtPath.rCubicTo(x0, y0, x1, y1, x2, y2)
                        }
                        lastX += x2
                        lastY += y2
                    }
                    "Q" -> {
                        builtPath.quadTo(x0, y0, x1, y1)
                        lastX = x1
                        lastY = y1
                    }
                    "q" -> {
                        builtPath.rQuadTo(x0, y0, x1, y1)
                        lastX += x1
                        lastY += y1
                    }
                    "H" -> {
                        builtPath.lineTo(x0, 0.0f)
                        lastX = x0
                        lastY = 0.0f
                    }
                    "h" -> {
                        builtPath.rLineTo(x0, 0f)
                        lastX += x0
                    }
                    "V" -> {
                        builtPath.lineTo(0.0f, x0)
                        lastX = 0.0f
                        lastY = x0
                    }
                    "v" -> {
                        builtPath.rLineTo(0f, x0)
                        lastY += x0
                    }
                }
            }
        }
        this.cachedPath = builtPath
        return builtPath
    }
}
