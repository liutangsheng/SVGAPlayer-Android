package com.opensource.svgaplayer.compose.dynamic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.text.BoringLayout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.opensource.svgaplayer.compose.parser.SVGAParser
import com.opensource.svgaplayer.compose.utils.log.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

internal data class ComposeTextSpec(
    val text: String,
    val style: TextStyle,
    val maxLines: Int,
    val overflow: TextOverflow,
)

@Stable
class SVGADynamicState {

    companion object {
        private const val TAG = "SVGADynamicState"
    }

    internal val versionState = mutableIntStateOf(0)

    internal val dynamicHidden = HashMap<String, Boolean>()
    internal val dynamicImage = HashMap<String, Bitmap>()
    internal val dynamicText = HashMap<String, String>()
    internal val dynamicTextPaint = HashMap<String, TextPaint>()
    internal val dynamicComposeText = HashMap<String, ComposeTextSpec>()
    internal val dynamicStaticLayoutText = HashMap<String, StaticLayout>()
    internal val dynamicBoringLayoutText = HashMap<String, BoringLayout>()
    internal val dynamicDrawer = HashMap<String, DrawScope.(frameIndex: Int, size: Size) -> Unit>()
    internal val clickAreaKeys = HashSet<String>()

    @Volatile
    internal var isTextDirty: Boolean = false

    private fun bumpVersion() {
        versionState.intValue = versionState.intValue + 1
    }

    fun setHidden(value: Boolean, forKey: String) {
        dynamicHidden[forKey] = value
        bumpVersion()
    }

    fun setDynamicImage(bitmap: Bitmap, forKey: String) {
        dynamicImage[forKey] = bitmap
        bumpVersion()
    }

    fun setDynamicImage(imageBitmap: ImageBitmap, forKey: String) {
        dynamicImage[forKey] = imageBitmap.asAndroidBitmap()
        bumpVersion()
    }

    fun setDynamicImage(url: String, forKey: String, scope: CoroutineScope? = null) {
        if (scope != null) {
            scope.launch {
                loadDynamicImage(url, forKey)
            }
            return
        }
        val handler = Handler(Looper.getMainLooper())
        SVGAParser.threadPoolExecutor.execute {
            val bitmap = fetchBitmap(url) ?: return@execute
            handler.post {
                setDynamicImage(bitmap, forKey)
            }
        }
    }

    suspend fun loadDynamicImage(url: String, forKey: String): Boolean {
        val bitmap = withContext(Dispatchers.IO) { fetchBitmap(url) } ?: return false
        setDynamicImage(bitmap, forKey)
        return true
    }

    private fun fetchBitmap(url: String): Bitmap? {
        val connection = (URL(url).openConnection() as? HttpURLConnection) ?: return null
        return try {
            connection.connectTimeout = 20 * 1000
            connection.readTimeout = 20 * 1000
            connection.requestMethod = "GET"
            connection.connect()
            connection.inputStream.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        } catch (e: Exception) {
            LogUtils.error(TAG, "Failed to load dynamic image: $url", e)
            null
        } finally {
            try {
                connection.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    fun setDynamicText(
        text: String,
        style: TextStyle,
        forKey: String,
        maxLines: Int = Int.MAX_VALUE,
        overflow: TextOverflow = TextOverflow.Ellipsis,
    ) {
        isTextDirty = true
        dynamicText.remove(forKey)
        dynamicTextPaint.remove(forKey)
        dynamicStaticLayoutText.remove(forKey)
        dynamicBoringLayoutText.remove(forKey)
        dynamicComposeText[forKey] = ComposeTextSpec(text, style, maxLines, overflow)
        bumpVersion()
    }

    fun setDynamicText(text: String, textPaint: TextPaint, forKey: String) {
        isTextDirty = true
        dynamicComposeText.remove(forKey)
        dynamicStaticLayoutText.remove(forKey)
        dynamicBoringLayoutText.remove(forKey)
        dynamicText[forKey] = text
        dynamicTextPaint[forKey] = textPaint
        bumpVersion()
    }

    fun setDynamicText(layoutText: StaticLayout, forKey: String) {
        isTextDirty = true
        dynamicComposeText.remove(forKey)
        dynamicText.remove(forKey)
        dynamicTextPaint.remove(forKey)
        dynamicBoringLayoutText.remove(forKey)
        dynamicStaticLayoutText[forKey] = layoutText
        bumpVersion()
    }

    fun setDynamicText(layoutText: BoringLayout, forKey: String) {
        isTextDirty = true
        dynamicComposeText.remove(forKey)
        dynamicText.remove(forKey)
        dynamicTextPaint.remove(forKey)
        dynamicStaticLayoutText.remove(forKey)
        BoringLayout.isBoring(layoutText.text, layoutText.paint)?.let {
            dynamicBoringLayoutText[forKey] = layoutText
        }
        bumpVersion()
    }

    fun setDynamicDrawer(
        forKey: String,
        drawer: DrawScope.(frameIndex: Int, size: Size) -> Unit,
    ) {
        dynamicDrawer[forKey] = drawer
        bumpVersion()
    }

    fun setClickArea(clickKey: String) {
        clickAreaKeys.add(clickKey)
        bumpVersion()
    }

    fun setClickArea(clickKeys: List<String>) {
        clickAreaKeys.addAll(clickKeys)
        bumpVersion()
    }

    fun clearDynamicObjects() {
        isTextDirty = true
        dynamicHidden.clear()
        dynamicImage.clear()
        dynamicText.clear()
        dynamicTextPaint.clear()
        dynamicComposeText.clear()
        dynamicStaticLayoutText.clear()
        dynamicBoringLayoutText.clear()
        dynamicDrawer.clear()
        clickAreaKeys.clear()
        bumpVersion()
    }

    internal fun hasDynamicText(): Boolean {
        return dynamicComposeText.isNotEmpty() ||
            dynamicText.isNotEmpty() ||
            dynamicBoringLayoutText.isNotEmpty() ||
            dynamicStaticLayoutText.isNotEmpty()
    }
}

@Composable
fun rememberSVGADynamicState(
    vararg keys: Any?,
    builder: SVGADynamicState.() -> Unit = {},
): SVGADynamicState {
    return remember(*keys) {
        SVGADynamicState().apply(builder)
    }
}
