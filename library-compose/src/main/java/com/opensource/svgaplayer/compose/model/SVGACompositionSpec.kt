package com.opensource.svgaplayer.compose.model

import java.io.InputStream

sealed interface SVGACompositionSpec {
    data class Asset(val assetName: String) : SVGACompositionSpec
    data class Url(val url: String) : SVGACompositionSpec
    data class File(val file: java.io.File) : SVGACompositionSpec
    data class RawRes(@param:androidx.annotation.RawRes val resId: Int) : SVGACompositionSpec
    data class Stream(
        val cacheKey: String,
        val openStream: () -> InputStream,
        val closeInputStream: Boolean = true,
    ) : SVGACompositionSpec
}
