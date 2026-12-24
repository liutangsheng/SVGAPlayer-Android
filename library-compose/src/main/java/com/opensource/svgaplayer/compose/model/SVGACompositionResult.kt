package com.opensource.svgaplayer.compose.model

sealed interface SVGACompositionResult {
    data object Loading : SVGACompositionResult
    data class Success(val composition: SVGAComposition) : SVGACompositionResult
    data class Error(val throwable: Throwable) : SVGACompositionResult

    val compositionOrNull: SVGAComposition?
        get() = (this as? Success)?.composition
}
