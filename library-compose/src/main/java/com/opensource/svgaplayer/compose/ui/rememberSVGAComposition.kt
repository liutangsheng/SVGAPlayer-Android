package com.opensource.svgaplayer.compose.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.opensource.svgaplayer.compose.cache.SVGACache
import com.opensource.svgaplayer.compose.model.SVGACompositionResult
import com.opensource.svgaplayer.compose.model.SVGACompositionSpec
import com.opensource.svgaplayer.compose.parser.SVGAParser

@Composable
fun rememberSVGAComposition(
    spec: SVGACompositionSpec?,
    frameSize: IntSize = IntSize.Zero,
    cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
): SVGACompositionResult {
    val context = LocalContext.current.applicationContext
    var result by remember(spec, frameSize, cacheType) {
        mutableStateOf<SVGACompositionResult>(SVGACompositionResult.Loading)
    }

    LaunchedEffect(spec, frameSize, cacheType) {
        if (spec == null) {
            result = SVGACompositionResult.Loading
            return@LaunchedEffect
        }
        result = SVGACompositionResult.Loading
        result = try {
            val composition = SVGAParser.shareParser().decode(
                context = context,
                spec = spec,
                frameSize = frameSize,
                cacheType = cacheType,
            )
            SVGACompositionResult.Success(composition)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SVGACompositionResult.Error(e)
        }
    }

    return result
}
