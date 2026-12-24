package com.opensource.svgaplayer.compose.utils

const val SVGA_ITERATIONS_INFINITE: Int = 0

data class SVGARect(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
)

data class SVGARange(
    val location: Int,
    val length: Int,
)

enum class SVGAFillMode {
    Backward,
    Forward,
    Clear,
}
