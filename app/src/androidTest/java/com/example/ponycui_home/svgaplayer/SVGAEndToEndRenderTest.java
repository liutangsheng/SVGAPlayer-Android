package com.example.ponycui_home.svgaplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.widget.ImageView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.opensource.svgaplayer.SVGADrawable;
import com.opensource.svgaplayer.SVGAParser;
import com.opensource.svgaplayer.SVGASoundManager;
import com.opensource.svgaplayer.SVGAVideoEntity;

import org.jetbrains.annotations.NotNull;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class SVGAEndToEndRenderTest {

    private Context context;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SVGASoundManager.INSTANCE.init();
        SVGAParser.Companion.shareParser().init(context);
    }

    private SVGAVideoEntity decodeAssetSync(String assetName) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<SVGAVideoEntity> ref = new AtomicReference<>();
        SVGAParser parser = new SVGAParser(context);
        parser.decodeFromAssets(assetName, new SVGAParser.ParseCompletion() {
            @Override
            public void onComplete(@NotNull SVGAVideoEntity videoItem) {
                ref.set(videoItem);
                latch.countDown();
            }

            @Override
            public void onError() {
                latch.countDown();
            }
        }, null);
        Assert.assertTrue("Timed out decoding " + assetName, latch.await(15, TimeUnit.SECONDS));
        SVGAVideoEntity entity = ref.get();
        Assert.assertNotNull("Failed to decode " + assetName, entity);
        return entity;
    }

    private int countNonTransparentPixels(Bitmap bitmap) {
        int count = 0;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 0) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    public void merryChristmas_allFramesRenderCleanlyWithBalancedCanvas() throws Exception {
        SVGAVideoEntity entity = decodeAssetSync("MerryChristmas.svga");
        Assert.assertEquals(160, entity.getFrames());
        SVGADrawable drawable = new SVGADrawable(entity);
        drawable.setScaleType(ImageView.ScaleType.FIT_CENTER);

        Bitmap bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        // Verify frames across start (audio trigger), maskPath animation (64..94), steady mask (100), end (159)
        int[] sampleFrames = {0, 10, 64, 74, 84, 94, 120, 159};
        for (int frame : sampleFrames) {
            bitmap.eraseColor(Color.TRANSPARENT);
            setDrawableFrame(drawable, frame);
            int before = canvas.getSaveCount();
            drawable.draw(canvas);
            Assert.assertEquals("Unbalanced saveCount on MerryChristmas frame " + frame, before, canvas.getSaveCount());
            if (frame >= 64 && frame <= 150) {
                Assert.assertTrue("Expected visible content on MerryChristmas frame " + frame,
                        countNonTransparentPixels(bitmap) > 500);
            }
        }
        drawable.stop();
        drawable.clear();
        bitmap.recycle();
    }

    @Test
    public void matteAssets_allFramesRenderNonEmptyMaskedPixelsAndBalancedCanvas() throws Exception {
        String[] matteAssets = {"matteBitmap.svga", "matteRect.svga", "matteBitmap_1.x.svga"};
        for (String asset : matteAssets) {
            SVGAVideoEntity entity = decodeAssetSync(asset);
            Assert.assertTrue("Expected frames > 0 for " + asset, entity.getFrames() > 0);
            SVGADrawable drawable = new SVGADrawable(entity);
            drawable.setScaleType(ImageView.ScaleType.FIT_CENTER);

            Bitmap bitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            int nonEmptyFrames = 0;
            for (int frame = 0; frame < entity.getFrames(); frame++) {
                bitmap.eraseColor(Color.TRANSPARENT);
                setDrawableFrame(drawable, frame);
                int before = canvas.getSaveCount();
                drawable.draw(canvas);
                Assert.assertEquals("Unbalanced saveCount on " + asset + " frame " + frame, before, canvas.getSaveCount());
                int visible = countNonTransparentPixels(bitmap);
                if (visible > 50) {
                    nonEmptyFrames++;
                }
                // Matte must actually mask out regions (cannot fill entire 400x600 canvas)
                Assert.assertTrue("Matte did not mask content on " + asset + " frame " + frame,
                        visible < (200 * 300) / 2);
            }
            Assert.assertTrue("Expected visible masked frames for " + asset, nonEmptyFrames > 0);
            drawable.stop();
            drawable.clear();
            bitmap.recycle();
        }
    }

    @Test
    public void multiMatteShapeClipAndAudioStress_allRealAssetsRenderSafely() throws Exception {
        // Covers multi-matte (Goddess: 4 mattes, Rocket: 3 mattes), stroked shape matte (gradientBorder),
        // oscillating/degenerate clipPaths (alarm, posche), and vector-heavy (750x80, EmptyState)
        String[] realAssets = {
                "Goddess.svga",
                "Rocket.svga",
                "gradientBorder.svga",
                "alarm.svga",
                "posche.svga",
                "750x80.svga",
                "EmptyState.svga"
        };
        Bitmap bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        for (String asset : realAssets) {
            SVGAVideoEntity entity = decodeAssetSync(asset);
            Assert.assertTrue("Expected frames > 0 for " + asset, entity.getFrames() > 0);
            SVGADrawable drawable = new SVGADrawable(entity);
            drawable.setScaleType(ImageView.ScaleType.FIT_CENTER);

            int total = entity.getFrames();
            int step = Math.max(1, total / 15);
            int nonEmpty = 0;
            for (int frame = 0; frame < total; frame += step) {
                bitmap.eraseColor(Color.TRANSPARENT);
                setDrawableFrame(drawable, frame);
                int before = canvas.getSaveCount();
                drawable.draw(canvas);
                Assert.assertEquals("Unbalanced saveCount on " + asset + " frame " + frame, before, canvas.getSaveCount());
                if (countNonTransparentPixels(bitmap) > 10) {
                    nonEmpty++;
                }
            }
            Assert.assertTrue("Expected visible frames on " + asset, nonEmpty > 0);
            drawable.stop();
            drawable.clear();
        }
        bitmap.recycle();
    }

    @Test
    public void merryChristmas_rapidAudioLifecycleAndSetVolumeStress() throws Exception {
        SVGAVideoEntity entity = decodeAssetSync("MerryChristmas.svga");
        SVGADrawable drawable = new SVGADrawable(entity);
        drawable.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        for (int i = 0; i < 10; i++) {
            setDrawableFrame(drawable, 0);
            drawable.draw(canvas);
            SVGASoundManager.INSTANCE.setVolume(0.0f, entity);
            drawable.pause();
            drawable.resume();
            SVGASoundManager.INSTANCE.setVolume(0.5f, null);
            drawable.stop();
        }
        SVGASoundManager.INSTANCE.setVolume(1.0f, null);
        drawable.clear();
        bitmap.recycle();
    }

    private void setDrawableFrame(SVGADrawable drawable, int frame) throws Exception {
        java.lang.reflect.Field clearedField = SVGADrawable.class.getDeclaredField("cleared");
        clearedField.setAccessible(true);
        clearedField.setBoolean(drawable, false);
        java.lang.reflect.Field frameField = SVGADrawable.class.getDeclaredField("currentFrame");
        frameField.setAccessible(true);
        frameField.setInt(drawable, frame);
    }
}
