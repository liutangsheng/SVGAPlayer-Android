package com.opensource.svgaplayer.compose.bitmap

import android.graphics.Bitmap
import android.graphics.BitmapFactory

internal abstract class SVGABitmapDecoder<T> {

    fun decodeBitmapFrom(data: T, reqWidth: Int, reqHeight: Int): Bitmap? {
        return BitmapFactory.Options().run {
            inJustDecodeBounds = (reqWidth > 0) && (reqHeight > 0)
            inPreferredConfig = Bitmap.Config.RGB_565

            val bitmap = onDecode(data, this)
            if (!inJustDecodeBounds) {
                return bitmap
            }

            inSampleSize = BitmapSampleSizeCalculator.calculate(this, reqWidth, reqHeight)
            inJustDecodeBounds = false
            onDecode(data, this)
        }
    }

    abstract fun onDecode(data: T, ops: BitmapFactory.Options): Bitmap?
}
