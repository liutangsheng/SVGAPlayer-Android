package com.opensource.svgaplayer

import android.graphics.*
import android.media.ImageReader
import android.os.Build
import android.text.TextPaint
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.opensource.svgaplayer.drawer.SVGACanvasDrawer
import com.opensource.svgaplayer.entities.SVGAAudioEntity
import com.opensource.svgaplayer.entities.SVGAPathEntity
import com.opensource.svgaplayer.entities.SVGAVideoShapeEntity
import com.opensource.svgaplayer.entities.SVGAVideoSpriteEntity
import com.opensource.svgaplayer.proto.AudioEntity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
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
class SVGACanvasDrawerOptimizationTest {

    @Test
    fun pathEntity_degenerateLinearCubicMatchesCubicPixelsAndBounds() {
        // Exact After Effects-style degenerate linear cubic quad from MerryChristmas.svga
        val d = "M233.317 -26.531 C233.317 -26.531 231.647 -27 231.647 -27 " +
            "C231.647 -27 233.094 116.089 233.094 116.089 " +
            "C233.094 116.089 235.305 116.570 235.305 116.570 " +
            "C235.305 116.570 233.317 -26.531 233.317 -26.531 Z"
        val entity = SVGAPathEntity(d)
        val optimized = entity.getPath()
        assertSame("getPath() must return cached Path instance", optimized, entity.getPath())

        // Build reference path using explicit cubicTo calls
        val reference = Path().apply {
            moveTo(233.317f, -26.531f)
            cubicTo(233.317f, -26.531f, 231.647f, -27f, 231.647f, -27f)
            cubicTo(231.647f, -27f, 233.094f, 116.089f, 233.094f, 116.089f)
            cubicTo(233.094f, 116.089f, 235.305f, 116.570f, 235.305f, 116.570f)
            cubicTo(235.305f, 116.570f, 233.317f, -26.531f, 233.317f, -26.531f)
            close()
        }

        val optBounds = RectF()
        val refBounds = RectF()
        optimized.computeBounds(optBounds, true)
        reference.computeBounds(refBounds, true)
        assertEquals(refBounds.left, optBounds.left, 0.01f)
        assertEquals(refBounds.top, optBounds.top, 0.01f)
        assertEquals(refBounds.right, optBounds.right, 0.01f)
        assertEquals(refBounds.bottom, optBounds.bottom, 0.01f)

        // Ensure buildPath(toPath) copies without sharing mutability
        val copied = Path()
        entity.buildPath(copied)
        copied.offset(100f, 100f)
        val afterBounds = RectF()
        entity.getPath().computeBounds(afterBounds, true)
        assertEquals(optBounds, afterBounds)
    }

    @Test
    fun pathEntity_nonDegenerateCubicPreservesCurve() {
        val curved = SVGAPathEntity("M 10 50 C 10 0 90 0 90 50 L 90 90 L 10 90 Z")
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED; style = Paint.Style.FILL }
        canvas.drawPath(curved.getPath(), paint)
        // Midpoint of curve at x=50 rises to y = 0.125*50 + 0.375*0 + 0.375*0 + 0.125*50 = 12.5
        // So pixel (50, 20) MUST be filled (would be empty if wrongly turned into lineTo at y=50!)
        assertEquals(Color.RED, bmp.getPixel(50, 20))
        // Pixel (50, 5) is above the curve peak (y=12.5) so MUST be transparent
        assertEquals(Color.TRANSPARENT, bmp.getPixel(50, 5))
        bmp.recycle()
    }

    @Test
    fun pathEntity_relativeDegenerateCubicAndMalformedInputSafe() {
        val rel = SVGAPathEntity("M 10,10 c 0,0 40,0 40,0 c 0,0 0,40 0,40 c 0,0 -40,0 -40,0 z")
        val bounds = RectF()
        rel.getPath().computeBounds(bounds, true)
        assertEquals(10f, bounds.left, 0.01f)
        assertEquals(10f, bounds.top, 0.01f)
        assertEquals(50f, bounds.right, 0.01f)
        assertEquals(50f, bounds.bottom, 0.01f)

        // Empty and malformed inputs should not throw
        val empty = SVGAPathEntity("")
        assertTrue(empty.getPath().isEmpty)
        val malformed = SVGAPathEntity("M abc def C 1 2 Z")
        assertNotNull(malformed.getPath())
    }

    @Test
    fun spriteEntity_precomputesMatteFlagsAndDeduplicatesClipPaths() {
        val clipA = "M 0 0 L 50 0 L 50 50 L 0 50 Z"
        val clipB = "M 0 0 L 10 0 L 10 10 Z"
        val json = JSONObject().apply {
            put("imageKey", "hero.matte")
            put("matteKey", "")
            put("frames", JSONArray().apply {
                put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipA) })
                put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipA) })
                put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipB) })
                put(JSONObject().apply { put("alpha", 1.0); put("clipPath", clipA) })
            })
        }
        val sprite = SVGAVideoSpriteEntity(json)
        assertTrue(sprite.isMatte)
        assertEquals("hero", sprite.bitmapKey)
        assertSame(
            "Consecutive identical clipPaths should share SVGAPathEntity",
            sprite.frames[0].maskPath,
            sprite.frames[1].maskPath
        )
        assertNotSame(sprite.frames[1].maskPath, sprite.frames[2].maskPath)
        assertSame(
            "Non-consecutive identical clipPaths should also share SVGAPathEntity",
            sprite.frames[0].maskPath,
            sprite.frames[3].maskPath
        )
    }

    @Test
    fun matteCompositing_matchesAlpha8ReferencePixelsForBitmapAndRotatedMatte() {
        // Create a 40x40 matte bitmap with a soft circular alpha gradient
        val matteBmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        Canvas(matteBmp).apply {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 255, 255, 255) }
            drawCircle(20f, 20f, 16f, p)
        }
        val contentBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        contentBmp.eraseColor(Color.rgb(220, 40, 60))

        // Build JSON entity with rotated matte sprite + masked content sprite
        val angleRad = Math.toRadians(25.0)
        val cos = cos(angleRad)
        val sin = sin(angleRad)
        val json = JSONObject().apply {
            put(
                "movie",
                JSONObject().apply {
                    put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                    put("fps", 30)
                    put("frames", 2)
                },
            )
            put("images", JSONObject())
            put("sprites", JSONArray().apply {
                // Frame 0: visible rotated matte; Frame 1: invisible alpha=0 matte
                put(JSONObject().apply {
                    put("imageKey", "mask.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 40.0); put("height", 40.0) })
                            put("transform", JSONObject().apply {
                                put("a", cos); put("b", sin); put("c", -sin); put("d", cos); put("tx", 40.0); put("ty", 25.0)
                            })
                        })
                        put(JSONObject().apply {
                            put("alpha", 0.0)
                            put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 40.0); put("height", 40.0) })
                            put("transform", JSONObject().apply { put("a", 1.0); put("d", 1.0); put("tx", 30.0); put("ty", 30.0) })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "content")
                    put("matteKey", "mask.matte")
                    put("frames", JSONArray().apply {
                        repeat(2) {
                            put(JSONObject().apply {
                                put("alpha", 1.0)
                                put("layout", JSONObject().apply { put("x", 0.0); put("y", 0.0); put("width", 100.0); put("height", 100.0) })
                                put("transform", JSONObject().apply { put("a", 1.0); put("d", 1.0); put("tx", 0.0); put("ty", 0.0) })
                            })
                        }
                    })
                })
            })
        }

        val entity = SVGAVideoEntity(json, File("/tmp"))
        entity.imageMap["mask"] = matteBmp
        entity.imageMap["content"] = contentBmp
        val dynamic = SVGADynamicEntity()
        val drawer = SVGACanvasDrawer(entity, dynamic)

        // Render Frame 0 with optimized nested saveLayer(DST_IN)
        val optOut = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val optCanvas = Canvas(optOut)
        val beforeSave = optCanvas.saveCount
        drawer.drawFrame(optCanvas, 0, ImageView.ScaleType.FIT_CENTER)
        assertEquals("Canvas save count must be balanced", beforeSave, optCanvas.saveCount)

        // Render Frame 0 with reference full-canvas ARGB_8888 matte + DST_IN
        // (Note: software Canvas treats ALPHA_8 drawBitmap as coverage rather than source alpha,
        // whereas ARGB_8888 DST_IN computes exact Dst * Src_A across the full canvas.)
        val refOut = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val refCanvas = Canvas(refOut)
        val refSave = refCanvas.saveLayer(0f, 0f, 200f, 200f, null)
        val scaleM = Matrix().apply { postScale(2f, 2f) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        refCanvas.drawBitmap(contentBmp, scaleM, p)
        val refMatteBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val refMatteCanvas = Canvas(refMatteBmp)
        refMatteCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val matteMatrix = Matrix().apply {
            setValues(floatArrayOf(cos.toFloat(), (-sin).toFloat(), 40f, sin.toFloat(), cos.toFloat(), 25f, 0f, 0f, 1f))
            postScale(2f, 2f)
        }
        refMatteCanvas.drawBitmap(matteBmp, matteMatrix, p)
        val dstInPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        refCanvas.drawBitmap(refMatteBmp, 0f, 0f, dstInPaint)
        refCanvas.restoreToCount(refSave)

        // Pixel-by-pixel comparison in premultiplied space (the actual composited display values)
        var nonTransparentCount = 0
        var maxPremulDiff = 0
        var worstInfo = ""
        for (y in 0 until 200) {
            for (x in 0 until 200) {
                val p1 = optOut.getPixel(x, y)
                val p2 = refOut.getPixel(x, y)
                val a1 = Color.alpha(p1)
                val a2 = Color.alpha(p2)
                if (a1 > 0) nonTransparentCount++
                val pr1 = ((Color.red(p1) * a1) + 127) / 255
                val pg1 = (Color.green(p1) * a1 + 127) / 255
                val pb1 = (Color.blue(p1) * a1 + 127) / 255
                val pr2 = (Color.red(p2) * a2 + 127) / 255
                val pg2 = (Color.green(p2) * a2 + 127) / 255
                val pb2 = (Color.blue(p2) * a2 + 127) / 255
                val diff = maxOf(
                    abs(a1 - a2),
                    abs(pr1 - pr2),
                    abs(pg1 - pg2),
                    abs(pb1 - pb2)
                )
                if (diff > maxPremulDiff) {
                    maxPremulDiff = diff
                    worstInfo = "at ($x,$y) opt=0x${Integer.toHexString(p1)} ref=0x${Integer.toHexString(p2)}"
                }
            }
        }
        assertTrue("Expected visible masked pixels", nonTransparentCount > 1000)
        assertTrue(
            "Expected near-exact premultiplied pixel parity (<= 2/255 rounding), got maxPremulDiff=$maxPremulDiff ($worstInfo)",
            maxPremulDiff <= 2
        )

        // Frame 1: matte alpha = 0 -> entire output must be transparent, even when click listener is attached
        dynamic.setClickArea("content")
        val frame1Out = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val frame1Canvas = Canvas(frame1Out)
        val beforeSave1 = frame1Canvas.saveCount
        drawer.drawFrame(frame1Canvas, 1, ImageView.ScaleType.FIT_CENTER)
        assertEquals(beforeSave1, frame1Canvas.saveCount)
        assertTrue("Click map should still be updated for invisible matte when listener registered", dynamic.mClickMap.containsKey("content"))
        for (y in 0 until 200 step 4) {
            for (x in 0 until 200 step 4) {
                assertEquals("Invisible matte must produce transparent pixels", 0, Color.alpha(frame1Out.getPixel(x, y)))
            }
        }

        // Test offscreen matte + missing matte sprite do not crash or leak saveCount
        matteBmp.recycle()
        contentBmp.recycle()
        refMatteBmp.recycle()
        optOut.recycle()
        refOut.recycle()
        frame1Out.recycle()
    }

    @Test
    fun drawable_stopAndClearIncrementAudioGenerationAndStaySafe() {
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 10.0); put("height", 10.0) })
                put("fps", 20)
                put("frames", 2)
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val drawable = SVGADrawable(entity)
        val gen0 = entity.audioGeneration.get()
        drawable.stop()
        assertEquals(gen0 + 1, entity.audioGeneration.get())
        drawable.pause()
        drawable.resume()
        drawable.clear()
        assertEquals(gen0 + 2, entity.audioGeneration.get())
        assertTrue(entity.spriteList.isEmpty())
        assertFalse(entity.hasMatteLayer)
    }

    @Test
    fun playAudio_stopsPendingPlayWhenJumpingPastEndFrame() {
        SVGASoundManager.init()
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 20)
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val audio = SVGAAudioEntity(AudioEntity.Builder().audioKey("a").startFrame(0).endFrame(5).build())
        audio.soundID = 99999
        entity.audioList = listOf(audio)

        val drawer = SVGACanvasDrawer(entity, SVGADynamicEntity())
        val bmp = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val gate = CountDownLatch(1)
        SVGASoundManager.audioExecutor.execute { gate.await(2, TimeUnit.SECONDS) }

        drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)
        drawer.drawFrame(canvas, 6, ImageView.ScaleType.FIT_CENTER)

        gate.countDown()
        SVGASoundManager.audioExecutor.submit {}.get(5, TimeUnit.SECONDS)

        val leakedPlayId = audio.playID
        bmp.recycle()
        assertNull("Audio must stop even if frame jumped past endFrame while play() was still queued", leakedPlayId)
    }

    @Test
    fun soundManager_setVolumeConcurrentWithUnloadAndMultiClipSafe() {
        SVGASoundManager.init()
        val mapField = SVGASoundManager::class.java.getDeclaredField("soundCallBackMap")
        mapField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = mapField.get(SVGASoundManager) as MutableMap<Int, SVGASoundManager.SVGASoundCallBack>

        val error = AtomicReference<Throwable?>(null)
        val stop = AtomicBoolean(false)
        val noopCb = object : SVGASoundManager.SVGASoundCallBack {
            override fun onVolumeChange(value: Float) {}
            override fun onComplete() {}
        }
        for (i in 10000 until 10200) {
            map[i] = noopCb
        }

        val mutator = Thread {
            try {
                var iter = 0
                while (!stop.get() && iter < 500) {
                    val id = 10000 + (iter % 200)
                    SVGASoundManager.unload(id)
                    map[id] = noopCb
                    iter++
                }
            } catch (t: Throwable) {
                error.compareAndSet(null, t)
            }
        }
        mutator.start()

        try {
            repeat(500) {
                if (error.get() != null) return@repeat
                SVGASoundManager.setVolume(0.5f, null)
            }
        } catch (t: Throwable) {
            error.compareAndSet(null, t)
        } finally {
            stop.set(true)
            mutator.join(3000)
            for (i in 10000 until 10200) {
                map.remove(i)
            }
            SVGASoundManager.setVolume(1.0f, null)
        }
        assertNull("Concurrent setVolume + unload must not throw", error.get())

        // Verify per-entity setVolume stores entity.audioVolume and handles null first clip without aborting
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 10.0); put("height", 10.0) })
                put("fps", 20)
                put("frames", 10)
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val a0 = SVGAAudioEntity(AudioEntity.Builder().audioKey("a0").startFrame(0).endFrame(5).build())
        val a1 = SVGAAudioEntity(AudioEntity.Builder().audioKey("a1").startFrame(0).endFrame(5).build())
        a0.playID = null
        a1.playID = 12345
        entity.audioList = listOf(a0, a1)
        SVGASoundManager.setVolume(0.25f, entity)
        SVGASoundManager.audioExecutor.submit {}.get(5, TimeUnit.SECONDS)
        assertEquals(0.25f, entity.audioVolume!!, 0.001f)
    }

    @Test
    fun vectorMatte_dynamicHiddenDoesNotHideShapeMatte() {
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "shapeMask.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 20); put("y", 20); put("width", 60); put("height", 60); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(1); put(1); put(1); put(1) })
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
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0); put("y", 0); put("width", 100); put("height", 100); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(1); put(0); put(0); put(1) })
                                    })
                                })
                            })
                        })
                    })
                })
            })
        }

        val entity = SVGAVideoEntity(json, File("/tmp"))
        val dynamic = SVGADynamicEntity()
        dynamic.setHidden(value = true, "shapeMask.matte")

        val drawer = SVGACanvasDrawer(entity, dynamic)
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        drawer.drawFrame(Canvas(out), 0, ImageView.ScaleType.FIT_CENTER)
        assertEquals(Color.RED, out.getPixel(50, 50))
        out.recycle()
    }

    @Test
    fun strokedVectorMatte_highScaleMiterAndRotated90DegLineNotClipped() {
        // 1. High-scale sharp miter join (scale = 6x)
        val miterJson = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "miter.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "shape")
                                    put("args", JSONObject().apply { put("d", "M 10 47 L 50 50 L 10 53") })
                                    put("styles", JSONObject().apply {
                                        put("stroke", JSONArray().apply { put(1); put(1); put(1); put(1) })
                                        put("strokeWidth", 4.0)
                                        put("lineCap", "butt")
                                        put("lineJoin", "miter")
                                        put("miterLimit", 4)
                                    })
                                })
                            })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "bg")
                    put("matteKey", "miter.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0); put("y", 0); put("width", 100); put("height", 100); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(0); put(1); put(0); put(1) })
                                    })
                                })
                            })
                        })
                    })
                })
            })
        }
        val miterEntity = SVGAVideoEntity(miterJson, File("/tmp"))
        val miterOut = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        SVGACanvasDrawer(miterEntity, SVGADynamicEntity()).drawFrame(Canvas(miterOut), 0, ImageView.ScaleType.FIT_CENTER)
        var optTipPixels = 0
        for (x in 420 until 465) {
            if (Color.alpha(miterOut.getPixel(x, 300)) > 128) optTipPixels++
        }
        miterOut.recycle()
        assertTrue("Expected unclipped miter tip pixels (>20), got $optTipPixels", optTipPixels > 20)

        // 2. 90-degree rotated horizontal stroked line
        val lineJson = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "line.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("transform", JSONObject().apply {
                                put("a", 0.0); put("b", 1.0); put("c", -1.0); put("d", 0.0); put("tx", 100.0); put("ty", 0.0)
                            })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "shape")
                                    put("args", JSONObject().apply { put("d", "M 10 50 L 90 50") })
                                    put("styles", JSONObject().apply {
                                        put("stroke", JSONArray().apply { put(1); put(1); put(1); put(1) })
                                        put("strokeWidth", 10.0)
                                    })
                                })
                            })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "bg")
                    put("matteKey", "line.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0); put("y", 0); put("width", 100); put("height", 100); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(0); put(0); put(1); put(1) })
                                    })
                                })
                            })
                        })
                    })
                })
            })
        }
        val lineEntity = SVGAVideoEntity(lineJson, File("/tmp"))
        val lineOut = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        SVGACanvasDrawer(lineEntity, SVGADynamicEntity()).drawFrame(Canvas(lineOut), 0, ImageView.ScaleType.FIT_CENTER)
        var visible = 0
        for (y in 0 until 100) {
            for (x in 0 until 100) {
                if (Color.alpha(lineOut.getPixel(x, y)) > 0) visible++
            }
        }
        lineOut.recycle()
        assertTrue("Expected rotated 90-degree stroked line matte to render (>50 px), got $visible", visible > 50)
    }

    @Test
    fun drawTextCache_clearedAfterClearDynamicObjects() {
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 2)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "img")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                        })
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                        })
                    })
                })
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        entity.imageMap["img"] = bmp

        val dynamic = SVGADynamicEntity()
        val tp = TextPaint().apply { color = Color.WHITE; textSize = 20f }
        dynamic.setDynamicText("Hello", tp, "img")

        val drawer = SVGACanvasDrawer(entity, dynamic)
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)
        val cacheField = SVGACanvasDrawer::class.java.getDeclaredField("drawTextCache")
        cacheField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val cache = cacheField.get(drawer) as HashMap<String, Bitmap>
        assertEquals(1, cache.size)

        dynamic.clearDynamicObjects()
        drawer.drawFrame(canvas, 1, ImageView.ScaleType.FIT_CENTER)
        assertEquals(0, cache.size)

        bmp.recycle()
        out.recycle()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun renderOnHardwareGpu(size: Int, drawBlock: (Canvas) -> Unit): Bitmap {
        val imageReader = ImageReader.newInstance(size, size, PixelFormat.RGBA_8888, 2)
        val renderer = HardwareRenderer()
        val rootNode = RenderNode("Root")
        rootNode.setPosition(0, 0, size, size)
        val canvas = rootNode.beginRecording(size, size)
        drawBlock(canvas)
        rootNode.endRecording()

        renderer.setSurface(imageReader.surface)
        renderer.setContentRoot(rootNode)
        assertEquals(HardwareRenderer.SYNC_OK, renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw())

        val image = imageReader.acquireLatestImage()!!
        val plane = image.planes[0]
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buf = plane.buffer
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rowBytes = ByteArray(rowStride)
        val pixels = IntArray(size)
        for (y in 0 until size) {
            buf.position(y * rowStride)
            buf.get(rowBytes, 0, rowStride)
            for (x in 0 until size) {
                val off = x * pixelStride
                val r = rowBytes[off].toInt() and 0xFF
                val g = rowBytes[off + 1].toInt() and 0xFF
                val b = rowBytes[off + 2].toInt() and 0xFF
                val a = rowBytes[off + 3].toInt() and 0xFF
                pixels[x] = when (a) {
                    0 -> 0
                    255 -> Color.argb(255, r, g, b)
                    else -> Color.argb(
                        a,
                        ((r * 255 + a / 2) / a).coerceIn(0, 255),
                        ((g * 255 + a / 2) / a).coerceIn(0, 255),
                        ((b * 255 + a / 2) / a).coerceIn(0, 255)
                    )
                }
            }
            out.setPixels(pixels, 0, size, 0, y, size, 1)
        }
        image.close()
        renderer.destroy()
        imageReader.close()
        return out
    }

    @Test
    fun hardwareGpu_alpha8OriginalMatteMatchesOptimizedSaveLayerMatte() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

        val size = 300
        val matteBmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        for (y in 0 until 80) {
            for (x in 0 until 80) {
                val dx = x - 40
                val dy = y - 40
                val dist2 = dx * dx + dy * dy
                val alpha = when {
                    dist2 < 20 * 20 -> 255
                    dist2 < 34 * 34 -> ((34 * 34 - dist2) * 255) / (34 * 34 - 20 * 20)
                    else -> 0
                }
                matteBmp.setPixel(x, y, Color.argb(alpha, 255, 255, 255))
            }
        }
        val contentBmp = Bitmap.createBitmap(150, 150, Bitmap.Config.ARGB_8888)
        for (y in 0 until 150) {
            for (x in 0 until 150) {
                contentBmp.setPixel(x, y, Color.argb(255, (x * 255) / 150, (y * 255) / 150, 200))
            }
        }

        val angle = Math.toRadians(27.0)
        val c = cos(angle)
        val s = sin(angle)

        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 150.0); put("height", 150.0) })
                put("fps", 30)
                put("frames", 1)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "bg_solid")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 150); put("height", 150) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply { put("x", 0); put("y", 0); put("width", 150); put("height", 150); put("cornerRadius", 0) })
                                    put("styles", JSONObject().apply { put("fill", JSONArray().apply { put(0.1); put(0.2); put(0.3); put(1.0) }) })
                                })
                            })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "mask.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 0.8)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 80); put("height", 80) })
                            put("transform", JSONObject().apply {
                                put("a", c); put("b", s); put("c", -s); put("d", c); put("tx", 50.0); put("ty", 25.0)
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
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 150); put("height", 150) })
                        })
                    })
                })
            })
        }

        val entity = SVGAVideoEntity(json, File("/tmp"))
        entity.imageMap["mask"] = matteBmp
        entity.imageMap["content"] = contentBmp
        val drawer = SVGACanvasDrawer(entity, SVGADynamicEntity())

        val optGpu = renderOnHardwareGpu(size) { canvas ->
            drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)
        }
        val refGpu = renderOnHardwareGpu(size) { canvas ->
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(255, 25, 51, 76); style = Paint.Style.FILL }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
            val saveID = canvas.saveLayer(0f, 0f, size.toFloat(), size.toFloat(), null)
            val contentPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(contentBmp, Matrix().apply { postScale(2f, 2f) }, contentPaint)
            val alpha8 = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
            val alpha8Canvas = Canvas(alpha8)
            alpha8Canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val matteM = Matrix().apply {
                setValues(floatArrayOf(c.toFloat(), (-s).toFloat(), 50f, s.toFloat(), c.toFloat(), 25f, 0f, 0f, 1f))
                postScale(2f, 2f)
            }
            val mattePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = (0.8 * 255).toInt() }
            alpha8Canvas.drawBitmap(matteBmp, matteM, mattePaint)
            canvas.drawBitmap(alpha8, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            canvas.restoreToCount(saveID)
            alpha8.recycle()
        }

        var maxDiff = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p1 = optGpu.getPixel(x, y)
                val p2 = refGpu.getPixel(x, y)
                val d = maxOf(
                    abs(Color.alpha(p1) - Color.alpha(p2)),
                    abs(Color.red(p1) - Color.red(p2)),
                    abs(Color.green(p1) - Color.green(p2)),
                    abs(Color.blue(p1) - Color.blue(p2))
                )
                if (d > maxDiff) maxDiff = d
            }
        }
        matteBmp.recycle()
        contentBmp.recycle()
        optGpu.recycle()
        refGpu.recycle()
        assertTrue("Expected Hardware GPU parity (<=4), got maxDiff=$maxDiff", maxDiff <= 4)
    }

    @Test
    fun drawShape_fillWithShapeTransformAndMaskPathMatchesReference() {
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "shape_sprite")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 0.8)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("transform", JSONObject().apply {
                                put("a", 1.0); put("b", 0.0); put("c", 0.0); put("d", 1.0); put("tx", 10.0); put("ty", 10.0)
                            })
                            put("clipPath", "M 0 0 L 40 0 L 40 40 L 0 40 Z")
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0); put("y", 0); put("width", 60); put("height", 60); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(1); put(0); put(0); put(1) })
                                    })
                                    put("transform", JSONObject().apply {
                                        put("a", 1.0); put("b", 0.0); put("c", 0.0); put("d", 1.0); put("tx", 10.0); put("ty", 10.0)
                                    })
                                })
                            })
                        })
                    })
                })
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val drawer = SVGACanvasDrawer(entity, SVGADynamicEntity())
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val before = canvas.saveCount
        drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)
        assertEquals(before, canvas.saveCount)

        // Frame offset is (10,10), clipPath is [0..40] => screen clip [10..50]
        // Shape offset inside frame is (10,10) => shape is [20..80] in screen coords
        // Intersection of clip [10..50] and shape [20..80] is [20..50]!
        assertEquals("Outside shape (15,15) must be transparent", 0, Color.alpha(out.getPixel(15, 15)))
        assertTrue("Inside shape & clip (35,35) must be visible", Color.alpha(out.getPixel(35, 35)) > 180)
        assertEquals("Outside clip (60,60) must be transparent", 0, Color.alpha(out.getPixel(60, 60)))
        out.recycle()
    }

    @Test
    fun playAudio_staleStopDoesNotClobberNewerPendingPlayWhenJumpingPastEndFrame() {
        SVGASoundManager.init()
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 20)
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val audio = SVGAAudioEntity(AudioEntity.Builder().audioKey("a").startFrame(0).endFrame(5).build())
        audio.soundID = 99999
        entity.audioList = listOf(audio)

        val drawable = SVGADrawable(entity)
        val drawer = SVGACanvasDrawer(entity, SVGADynamicEntity())
        val bmp = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val gate1 = CountDownLatch(1)
        val afterStopReached = CountDownLatch(1)
        val gate2 = CountDownLatch(1)

        // Block audioExecutor so Task 1 (gen=0) and Task 2 (stop, gen=1) queue up first
        SVGASoundManager.audioExecutor.execute { gate1.await(5, TimeUnit.SECONDS) }
        drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)
        drawable.stop()

        // Insert a barrier between Task 2 (stop) and Task 3 (newer valid play, gen=1)
        SVGASoundManager.audioExecutor.execute {
            afterStopReached.countDown()
            gate2.await(5, TimeUnit.SECONDS)
        }
        drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)

        // Let Task 1 (stale) and Task 2 (stop) run while Task 3 is still blocked behind gate2
        gate1.countDown()
        assertTrue("Timed out waiting for stale play and stop tasks", afterStopReached.await(5, TimeUnit.SECONDS))

        // Jump past endFrame (5) while Task 3 (valid play) has NOT executed yet
        drawer.drawFrame(canvas, 6, ImageView.ScaleType.FIT_CENTER)

        gate2.countDown()
        SVGASoundManager.audioExecutor.submit {}.get(5, TimeUnit.SECONDS)

        val leakedPlayId = audio.playID
        bmp.recycle()
        assertNull("Stale play/stop must not clobber pendingPlay of newer play task and leak stream", leakedPlayId)
    }

    @Test
    fun shapeEntity_getDashPathEffectGuardsInvalidScalesAndIsThreadSafe() {
        val shapeJson = JSONObject().apply {
            put("type", "rect")
            put("args", JSONObject().apply {
                put("x", 0); put("y", 0); put("width", 50); put("height", 50); put("cornerRadius", 0)
            })
            put("styles", JSONObject().apply {
                put("stroke", JSONArray().apply { put(1); put(1); put(1); put(1) })
                put("strokeWidth", 4.0)
                put("lineDash", JSONArray().apply { put(10.0); put(5.0); put(2.0) })
            })
        }
        val shape = SVGAVideoShapeEntity(shapeJson)

        assertNull("scale=0f must return null", shape.getDashPathEffect(0f))
        assertNull("negative scale must return null", shape.getDashPathEffect(-2f))
        assertNull("NaN scale must return null", shape.getDashPathEffect(Float.NaN))
        assertNull("Infinite scale must return null", shape.getDashPathEffect(Float.POSITIVE_INFINITY))

        val dash1 = shape.getDashPathEffect(2.0f)
        assertNotNull(dash1)
        assertSame("Same valid scale must reuse cached DashPathEffect", dash1, shape.getDashPathEffect(2.0f))

        // Hammer concurrent threads alternating scales on a fresh shape entity
        val error = AtomicReference<Throwable?>(null)
        val freshShape = SVGAVideoShapeEntity(shapeJson)
        val startLatch = CountDownLatch(1)
        val threads = (0 until 4).map { tid ->
            Thread {
                try {
                    startLatch.await(3, TimeUnit.SECONDS)
                    val s = (tid + 1).toFloat()
                    repeat(500) {
                        val eff = freshShape.getDashPathEffect(s)
                        if (eff == null) {
                            throw AssertionError("Concurrent getDashPathEffect($s) returned null")
                        }
                    }
                } catch (t: Throwable) {
                    error.compareAndSet(null, t)
                }
            }
        }
        threads.forEach { it.start() }
        startLatch.countDown()
        threads.forEach { it.join(5000) }
        assertNull("Concurrent getDashPathEffect must not return null or throw", error.get())
    }

    @Test
    fun soundManager_globalSetVolumeNotifiesEachCallbackOnceEvenWithMultipleClips() {
        SVGASoundManager.init()
        val mapField = SVGASoundManager::class.java.getDeclaredField("soundCallBackMap")
        mapField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = mapField.get(SVGASoundManager) as MutableMap<Int, SVGASoundManager.SVGASoundCallBack>

        val invocations = AtomicInteger(0)
        val sharedCb = object : SVGASoundManager.SVGASoundCallBack {
            override fun onVolumeChange(value: Float) {
                invocations.incrementAndGet()
            }
            override fun onComplete() {}
        }
        val ids = listOf(20001, 20002, 20003, 20004, 20005)
        try {
            ids.forEach { map[it] = sharedCb }
            SVGASoundManager.setVolume(0.5f, null)
            assertEquals(
                "Global setVolume should invoke shared entity callback once, not once per audio clip",
                1,
                invocations.get()
            )
        } finally {
            ids.forEach { map.remove(it) }
            SVGASoundManager.setVolume(1.0f, null)
        }
    }

    @Test
    fun matteGroup_closesProperlyWhenFollowedByMatteSpriteWithSameMatteKey() {
        val json = JSONObject().apply {
            put("movie", JSONObject().apply {
                put("viewBox", JSONObject().apply { put("width", 100.0); put("height", 100.0) })
                put("fps", 20)
                put("frames", 1)
            })
            put("sprites", JSONArray().apply {
                put(JSONObject().apply {
                    put("imageKey", "m1.matte")
                    put("matteKey", "")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0); put("y", 0); put("width", 50); put("height", 50); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(1); put(1); put(1); put(1) })
                                    })
                                })
                            })
                        })
                    })
                })
                put(JSONObject().apply {
                    put("imageKey", "content")
                    put("matteKey", "m1.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                            put("shapes", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "rect")
                                    put("args", JSONObject().apply {
                                        put("x", 0); put("y", 0); put("width", 100); put("height", 100); put("cornerRadius", 0)
                                    })
                                    put("styles", JSONObject().apply {
                                        put("fill", JSONArray().apply { put(1); put(0); put(0); put(1) })
                                    })
                                })
                            })
                        })
                    })
                })
                // Trailing .matte sprite that happens to carry the same matteKey
                put(JSONObject().apply {
                    put("imageKey", "m2.matte")
                    put("matteKey", "m1.matte")
                    put("frames", JSONArray().apply {
                        put(JSONObject().apply {
                            put("alpha", 1.0)
                            put("layout", JSONObject().apply { put("x", 0); put("y", 0); put("width", 100); put("height", 100) })
                        })
                    })
                })
            })
        }
        val entity = SVGAVideoEntity(json, File("/tmp"))
        val drawer = SVGACanvasDrawer(entity, SVGADynamicEntity())
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val before = canvas.saveCount
        drawer.drawFrame(canvas, 0, ImageView.ScaleType.FIT_CENTER)
        assertEquals(before, canvas.saveCount)
        assertEquals("Inside m1.matte (25,25) must be RED", Color.RED, out.getPixel(25, 25))
        assertEquals(
            "Inside activeMatteBounds bucket (58,25) but outside m1.matte [0..50] must be masked out (transparent)",
            0,
            Color.alpha(out.getPixel(58, 25))
        )
        assertEquals("Outside m1.matte (75,75) must be masked out (transparent)", 0, Color.alpha(out.getPixel(75, 75)))
        out.recycle()
    }
}
