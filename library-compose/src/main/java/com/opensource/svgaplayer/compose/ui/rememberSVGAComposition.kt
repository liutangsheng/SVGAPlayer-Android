package com.opensource.svgaplayer.compose.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.opensource.svgaplayer.compose.cache.SVGACache
import com.opensource.svgaplayer.compose.model.SVGAComposition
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

    DisposableEffect(spec, frameSize, cacheType) {
        onDispose {
            (result as? SVGACompositionResult.Success)?.composition?.clear()
        }
    }

    LaunchedEffect(spec, frameSize, cacheType) {
        if (spec == null) {
            result = SVGACompositionResult.Loading
            return@LaunchedEffect
        }
        result = SVGACompositionResult.Loading
        var decoded: SVGAComposition? = null
        result = try {
            decoded = SVGAParser.shareParser().decode(
                context = context,
                spec = spec,
                frameSize = frameSize,
                cacheType = cacheType,
            )
            SVGACompositionResult.Success(decoded)
        } catch (e: kotlinx.coroutines.CancellationException) {
            decoded?.clear()
            throw e
        } catch (e: Exception) {
            decoded?.clear()
            SVGACompositionResult.Error(e)
        }
    }

    return result
}
