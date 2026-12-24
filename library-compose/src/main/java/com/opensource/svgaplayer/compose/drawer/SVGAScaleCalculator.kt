package com.opensource.svgaplayer.compose.drawer

import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

internal class SVGAScaleCalculator {

    var tranFx: Float = 0f
        private set
    var tranFy: Float = 0f
        private set
    var scaleFx: Float = 1f
        private set
    var scaleFy: Float = 1f
        private set
    var ratioX: Boolean = false
        private set

    fun calculate(
        canvasWidth: Float,
        canvasHeight: Float,
        videoWidth: Float,
        videoHeight: Float,
        contentScale: ContentScale,
        alignment: Alignment,
        layoutDirection: LayoutDirection,
    ) {
        tranFx = 0f
        tranFy = 0f
        scaleFx = 1f
        scaleFy = 1f
        ratioX = false
        if ((canvasWidth <= 0f) || (canvasHeight <= 0f) || (videoWidth <= 0f) || (videoHeight <= 0f)) {
            return
        }

        val scaleFactor = contentScale.computeScaleFactor(
            srcSize = Size(videoWidth, videoHeight),
            dstSize = Size(canvasWidth, canvasHeight),
        )
        scaleFx = scaleFactor.scaleX
        scaleFy = scaleFactor.scaleY

        val scaledW = videoWidth * scaleFx
        val scaledH = videoHeight * scaleFy

        if (alignment is BiasAlignment) {
            val resolvedBiasX = if (layoutDirection == LayoutDirection.Rtl) {
                -alignment.horizontalBias
            } else {
                alignment.horizontalBias
            }
            tranFx = (canvasWidth - scaledW) * (1f + resolvedBiasX) / 2f
            tranFy = (canvasHeight - scaledH) * (1f + alignment.verticalBias) / 2f
        } else {
            val alignedOffset = alignment.align(
                size = IntSize(scaledW.roundToInt(), scaledH.roundToInt()),
                space = IntSize(canvasWidth.roundToInt(), canvasHeight.roundToInt()),
                layoutDirection = layoutDirection,
            )
            tranFx = alignedOffset.x.toFloat()
            tranFy = alignedOffset.y.toFloat()
        }

        ratioX = if (scaleFx != scaleFy) {
            (canvasWidth / videoWidth) > (canvasHeight / videoHeight)
        } else {
            (videoWidth / videoHeight) > (canvasWidth / canvasHeight)
        }
    }
}
