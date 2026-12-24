package com.opensource.svgaplayer.compose

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.media.ImageReader
import android.os.Build
import android.text.TextPaint
import androidx.annotation.RequiresApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.opensource.svgaplayer.compose.audio.SVGASoundManager
import com.opensource.svgaplayer.compose.drawer.SVGAComposeDrawer
import com.opensource.svgaplayer.compose.drawer.SVGAScaleCalculator
import com.opensource.svgaplayer.compose.dynamic.SVGADynamicState
import com.opensource.svgaplayer.compose.entities.SVGAAudioEntity
import com.opensource.svgaplayer.compose.entities.SVGAPathEntity
import com.opensource.svgaplayer.compose.entities.SVGAVideoShapeEntity
import com.opensource.svgaplayer.compose.entities.SVGAVideoSpriteEntity
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.proto.AudioEntity
import com.opensource.svgaplayer.compose.utils.SVGARect
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class SVGAComposeRenderTest {

    @Test
    fun pathEntity_simplifiesDegenerateLinearCubicAndPreservesCurves() {
        val linearCubic = SVGAPathEntity("M 10 10 C 10 10 50 10 50 10 C 50 10 50 50 50 50 Z")
        val bounds = RectF()
        linearCubic.getPath().computeBounds(bounds, true)
        assertEquals(10f, bounds.left, 0.01f)
        assertEquals(10f, bounds.top, 0.01f)
        assertEquals(50f, bounds.right, 0.01f)
        assertEquals(50f, bounds.bottom, 0.01f)
        assertSame(linearCubic.getPath(), linearCubic.getPath())

        val curved = SVGAPathEntity("M 10 50 C 10 0 90 0 90 50 L 90 90 L 10 90 Z")
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawPath(curved.getPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED })
        assertEquals(Color.RED, bmp.getPixel(50, 20))
        assertEquals(Color.TRANSPARENT, bmp.getPixel(50, 5))
        bmp.recycle()
    }

    @Test
    fun spriteEntity_precomputesMatteAndDeduplicatesNonConsecutiveClipPaths() {
        val clipA = "M 0 0 L 50 0 L 50 50 Z"
        val clipB = "M 0 0 L 20 0 L 20 20 Z"
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 3)
            })
            put("images", JSONObject())
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "hero.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipA) })
                        put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipB) })
                        put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipA) })
                    })
                })
            })
        }
        val composition = SVGAComposition(json, File("/tmp"))
        val sprite = composition.spriteList.first()
        assertTrue(composition.hasMatteLayer)
        assertTrue(sprite.isMatte)
        assertEquals("hero", sprite.bitmapKey)
        assertSame(sprite.frames[0].maskPath, sprite.frames[2].maskPath)
    }

    @Test
    fun scaleCalculator_supportsContentScaleAlignmentAndRtl() {
        val calc = SVGAScaleCalculator()
        calc.calculate(400f, 200f, 100f, 100f, ContentScale.Fit, Alignment.Center, LayoutDirection.Ltr)
        assertEquals(2f, calc.scaleFx, 0.001f)
        assertEquals(2f, calc.scaleFy, 0.001f)
        assertEquals(100f, calc.tranFx, 0.01f)
        assertEquals(0f, calc.tranFy, 0.01f)

        calc.calculate(400f, 200f, 100f, 100f, ContentScale.Fit, Alignment.CenterStart, LayoutDirection.Rtl)
        assertEquals(200f, calc.tranFx, 0.01f)

        calc.calculate(400f, 200f, 100f, 100f, ContentScale.Crop, Alignment.Center, LayoutDirection.Ltr)
        assertEquals(4f, calc.scaleFx, 0.001f)
        assertEquals(-100f, calc.tranFy, 0.01f)

        calc.calculate(400f, 200f, 100f, 100f, ContentScale.FillBounds, Alignment.TopStart, LayoutDirection.Ltr)
        assertEquals(4f, calc.scaleFx, 0.001f)
        assertEquals(2f, calc.scaleFy, 0.001f)
        assertEquals(0f, calc.tranFx, 0.01f)
        assertEquals(0f, calc.tranFy, 0.01f)
    }

    @Test
    fun matteCompositing_matchesAlpha8ReferenceOnSoftwareAndHardwareGpu() {
        val matteBmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        Canvas(matteBmp).drawCircle(
            20f,
            20f,
            16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 255, 255, 255) },
        )
        val contentBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(220, 40, 60))
        }
        val angleRad = Math.toRadians(25.0)
        val cos = cos(angleRad)
        val sin = sin(angleRad)
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 30)
                put("frames", 1)
            })
            put("images", JSONObject())
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "mask.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 40.0); put("height", 40.0) })
                            put("transform", JSONObject().apply {
                                put("a", cos); put("b", sin); put("c", -sin); put("d", cos); put("tx", 40.0); put("ty", 20.0)
                            })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "content")
                    put("matteKey", "mask.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 100.0); put("height", 100.0) })
                        })
                    })
                })
            })
        }
        val composition = SVGAComposition(json, File("/tmp")).apply {
            imageMap["mask"] = matteBmp
            imageMap["content"] = contentBmp
        }
        val drawer = SVGAComposeDrawer(composition)

        val drawRef: (Canvas) -> Unit = { canvas ->
            val scale = 2f
            val save = canvas.saveLayer(0f, 0f, 200f, 200f, null)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(contentBmp, Matrix().apply { postScale(scale, scale) }, paint)
            val refMatteBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            val refMatteCanvas = Canvas(refMatteBmp)
            refMatteCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val m = Matrix().apply {
                setValues(floatArrayOf(cos.toFloat(), (-sin).toFloat(), 40f, sin.toFloat(), cos.toFloat(), 20f, 0f, 0f, 1f))
                postScale(scale, scale)
            }
            refMatteCanvas.drawBitmap(matteBmp, m, paint)
            canvas.drawBitmap(refMatteBmp, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            canvas.restoreToCount(save)
            refMatteBmp.recycle()
        }

        val optOut = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        drawer.drawFrameToCanvas(Canvas(optOut), 0, null, ContentScale.Fit, Alignment.Center, true)
        val refOut = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        drawRef(Canvas(refOut))
        assertPremulClose("Software matte mismatch", optOut, refOut, 200, 4)
        optOut.recycle()
        refOut.recycle()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val drawGpuRef: (Canvas) -> Unit = { canvas ->
                val scale = 2f
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val dstInPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
                val save = canvas.saveLayer(0f, 0f, 200f, 200f, null)
                canvas.drawBitmap(contentBmp, Matrix().apply { postScale(scale, scale) }, paint)
                val matteSave = canvas.saveLayer(0f, 0f, 200f, 200f, dstInPaint)
                val m = Matrix().apply {
                    setValues(floatArrayOf(cos.toFloat(), (-sin).toFloat(), 40f, sin.toFloat(), cos.toFloat(), 20f, 0f, 0f, 1f))
                    postScale(scale, scale)
                }
                canvas.drawBitmap(matteBmp, m, paint)
                canvas.restoreToCount(matteSave)
                canvas.restoreToCount(save)
            }
            val gpuOpt = renderOnHardwareGpu(200) { c ->
                drawer.drawFrameToCanvas(c, 0, null, ContentScale.Fit, Alignment.Center, true)
            }
            val gpuRefFullCanvas = renderOnHardwareGpu(200, drawGpuRef)
            val gpuRefFromCpu = renderOnHardwareGpu(200, drawRef)
            assertPremulClose("Hardware GPU vs full-canvas GPU matte mismatch", gpuOpt, gpuRefFullCanvas, 200, 4)
            assertPremulClose("Hardware GPU vs CPU reference matte mismatch", gpuOpt, gpuRefFromCpu, 200, 16)
            gpuOpt.recycle()
            gpuRefFullCanvas.recycle()
            gpuRefFromCpu.recycle()
        }

        matteBmp.recycle()
        contentBmp.recycle()
    }

    @Test
    fun vectorMatte_dynamicHiddenDoesNotHideShapeAndTrailingMatteClosesGroup() {
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("images", JSONObject())
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "shapeMask.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0.0); put("y", 0.0); put("width", 50.0); put("height", 50.0); put("cornerRadius", 0.0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray(listOf(1.0, 1.0, 1.0, 1.0)))
                                    })
                                })
                            })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "content")
                    put("matteKey", "shapeMask.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 100.0); put("height", 100.0) })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "second.matte")
                    put("matteKey", "shapeMask.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply { put("alpha", 1.0) })
                    })
                })
            })
        }
        val content = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val composition = SVGAComposition(json, File("/tmp")).apply { imageMap["content"] = content }
        val dynamic = SVGADynamicState().apply { setHidden(true, "shapeMask.matte") }
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        SVGAComposeDrawer(composition).drawFrameToCanvas(
            Canvas(out),
            0,
            dynamic,
            ContentScale.Fit,
            Alignment.Center,
            true,
        )
        assertEquals(Color.RED, out.getPixel(25, 25))
        assertEquals("Outside shapeMask [0..50] inside bucket must be transparent", 0, Color.alpha(out.getPixel(58, 25)))
        out.recycle()
        content.recycle()
    }

    @Test
    fun dashPathEffect_guardsInvalidScalesAndCachesSafely() {
        val shapeJson = JSONObject().apply {
            put("type", "rect")
            put("args", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 10.0); put("height", 10.0); put("cornerRadius", 0.0) })
            put("styles", JSONObject().apply { put("lineDash", JSONArray(listOf(4.0, 2.0, 1.0))) })
        }
        val shape = SVGAVideoShapeEntity(shapeJson)
        assertNull(shape.getDashPathEffect(0f))
        assertNull(shape.getDashPathEffect(-1f))
        assertNull(shape.getDashPathEffect(Float.NaN))
        assertNull(shape.getDashPathEffect(Float.POSITIVE_INFINITY))
        val first = shape.getDashPathEffect(2f)
        assertNotNull(first)
        assertSame(first, shape.getDashPathEffect(2f))
    }

    @Test
    fun soundManager_globalSetVolumeDeduplicatesCallbacksPerComposition() {
        SVGASoundManager.init()
        val callCount = AtomicInteger(0)
        val callback = object : SVGASoundManager.SVGASoundCallBack {
            override fun onVolumeChange(value: Float) {
                callCount.incrementAndGet()
            }

            override fun onComplete() {}
        }
        val mapField = SVGASoundManager::class.java.getDeclaredField("soundCallBackMap").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val map = mapField.get(SVGASoundManager) as java.util.concurrent.ConcurrentHashMap<Int, SVGASoundManager.SVGASoundCallBack>
        map[99001] = callback
        map[99002] = callback
        map[99003] = callback
        try {
            SVGASoundManager.setVolume(0.5f, null)
            assertEquals(1, callCount.get())
        } finally {
            map.remove(99001)
            map.remove(99002)
            map.remove(99003)
        }
    }

    @Test
    fun audio_staleStopDoesNotClobberNewerPendingPlayWhenJumpingPastEndFrame() {
        SVGASoundManager.init()
        val audio = SVGAAudioEntity(
            AudioEntity.Builder()
                .audioKey("clip")
                .startFrame(0)
                .endFrame(5)
                .startTime(0)
                .totalTime(1000)
                .build(),
        ).apply { soundID = -1 }
        val composition = SVGAComposition(SVGARect(0.0, 0.0, 10.0, 10.0), 20, 10, emptyList(), audioList = listOf(audio))
        val drawer = SVGAComposeDrawer(composition)
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        SVGASoundManager.audioExecutor.execute {
            entered.countDown()
            gate.await(5, TimeUnit.SECONDS)
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        // Enqueue startFrame=0 (Task 1), stop (Task 2), startFrame=0 (Task 3), then jump past endFrame=5 (Task 4)
        val c = Canvas(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
        drawer.drawFrameToCanvas(c, 0, null, ContentScale.Fit, Alignment.Center, true, playAudioEnabled = true)
        composition.stopAudio()
        drawer.drawFrameToCanvas(c, 0, null, ContentScale.Fit, Alignment.Center, true, playAudioEnabled = true)
        drawer.drawFrameToCanvas(c, 6, null, ContentScale.Fit, Alignment.Center, true, playAudioEnabled = true)
        gate.countDown()

        SVGASoundManager.audioExecutor.submit {}.get(5, TimeUnit.SECONDS)
        assertNull(audio.playID)
        assertEquals(0, audio.pendingPlayCount.get())
    }

    @Test
    fun dynamicState_composeTextClearsCacheOnClearDynamicObjects() {
        val baseBitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 80.0); put("height", 40.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("images", JSONObject())
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "label")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 80.0); put("height", 40.0) })
                        })
                    })
                })
            })
        }
        val composition = SVGAComposition(json, File("/tmp")).apply { imageMap["label"] = baseBitmap }
        val dynamic = SVGADynamicState()
        dynamic.setDynamicText("Hello", TextStyle(fontSize = 14.sp), "label")
        val drawer = SVGAComposeDrawer(composition)
        val out = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        drawer.drawFrameToCanvas(
            Canvas(out),
            0,
            dynamic,
            ContentScale.Fit,
            Alignment.Center,
            true,
            textMeasurer = TextMeasurer(
                defaultFontFamilyResolver = androidx.compose.ui.text.font.createFontFamilyResolver(
                    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext,
                ),
                defaultDensity = Density(1f),
                defaultLayoutDirection = LayoutDirection.Ltr,
            ),
        )
        val cacheField = SVGAComposeDrawer::class.java.getDeclaredField("drawTextCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = cacheField.get(drawer) as HashMap<String, Bitmap>
        assertEquals(1, cache.size)

        dynamic.clearDynamicObjects()
        drawer.drawFrameToCanvas(Canvas(out), 0, dynamic, ContentScale.Fit, Alignment.Center, true)
        assertEquals(0, cache.size)

        // Ensure ImageBitmap overload compiles and sets image cleanly
        val imgBmp: ImageBitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImageBitmap()
        dynamic.setDynamicImage(imgBmp, "label")
        assertTrue(dynamic.dynamicImage.containsKey("label"))
        // Silence TextPaint/FontFamily unused warnings if not used
        assertNotNull(TextPaint())
        assertNotNull(FontFamily.Default)
        out.recycle()
        baseBitmap.recycle()
    }

    @Test
    fun soundManager_concurrentUnloadAndSetVolumeDoNotCrash() {
        SVGASoundManager.init()
        val failed = AtomicReference<Throwable?>(null)
        val stop = AtomicBoolean(false)
        val reader = Thread {
            var i = 0
            while (!stop.get() && (i < 300)) {
                try {
                    SVGASoundManager.setVolume(0.4f, null)
                } catch (t: Throwable) {
                    failed.compareAndSet(null, t)
                }
                i++
            }
        }
        val writer = Thread {
            var i = 0
            while (!stop.get() && (i < 300)) {
                try {
                    SVGASoundManager.unload(88000 + (i % 5))
                } catch (t: Throwable) {
                    failed.compareAndSet(null, t)
                }
                i++
            }
        }
        reader.start()
        writer.start()
        reader.join(5000)
        writer.join(5000)
        stop.set(true)
        assertNull("Concurrent error: ${failed.get()}", failed.get())
    }

    private fun assertPremulClose(label: String, opt: Bitmap, ref: Bitmap, size: Int, maxAllowed: Int) {
        var nonTransparent = 0
        var maxDiff = 0
        var worst = ""
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p1 = opt.getPixel(x, y)
                val p2 = ref.getPixel(x, y)
                val a1 = Color.alpha(p1)
                val a2 = Color.alpha(p2)
                if (a1 > 0) nonTransparent++
                val pr1 = ((Color.red(p1) * a1) + 127) / 255
                val pg1 = ((Color.green(p1) * a1) + 127) / 255
                val pb1 = ((Color.blue(p1) * a1) + 127) / 255
                val pr2 = ((Color.red(p2) * a2) + 127) / 255
                val pg2 = ((Color.green(p2) * a2) + 127) / 255
                val pb2 = ((Color.blue(p2) * a2) + 127) / 255
                val diff = maxOf(abs(a1 - a2), abs(pr1 - pr2), abs(pg1 - pg2), abs(pb1 - pb2))
                if (diff > maxDiff) {
                    maxDiff = diff
                    worst = "at ($x,$y) opt=0x${Integer.toHexString(p1)} ref=0x${Integer.toHexString(p2)}"
                }
            }
        }
        assertTrue("$label: expected non-transparent pixels", nonTransparent > 100)
        assertTrue("$label: max premul diff $maxDiff > $maxAllowed ($worst)", maxDiff <= maxAllowed)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun renderOnHardwareGpu(size: Int, drawBlock: (Canvas) -> Unit): Bitmap {
        val reader = ImageReader.newInstance(size, size, PixelFormat.RGBA_8888, 2)
        val renderer = HardwareRenderer()
        val node = android.graphics.RenderNode("svga-compose-parity").apply {
            setPosition(0, 0, size, size)
        }
        val recCanvas = node.beginRecording(size, size)
        recCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        drawBlock(recCanvas)
        node.endRecording()
        renderer.setSurface(reader.surface)
        renderer.setContentRoot(node)
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = reader.acquireLatestImage()
        val plane = image.planes[0]
        val rowBytes = size * 4
        val packed = ByteArray(rowBytes * size)
        val buffer = plane.buffer
        for (y in 0 until size) {
            buffer.position(y * plane.rowStride)
            buffer.get(packed, y * rowBytes, rowBytes)
        }
        image.close()
        renderer.destroy()
        reader.close()
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
            copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(packed))
        }
    }
}
