package com.opensource.svgaplayer.compose.utils.log

internal object LogUtils {
    private const val TAG = "SVGAComposeLog"

    fun info(tag: String = TAG, msg: String) {
        if (!SVGALogger.isLogEnabled()) return
        SVGALogger.getSVGALogger()?.info(tag, msg)
    }

    fun debug(tag: String = TAG, msg: String) {
        if (!SVGALogger.isLogEnabled()) return
        SVGALogger.getSVGALogger()?.debug(tag, msg)
    }

    fun warn(tag: String = TAG, msg: String) {
        if (!SVGALogger.isLogEnabled()) return
        SVGALogger.getSVGALogger()?.warn(tag, msg)
    }

    fun error(tag: String = TAG, msg: String) {
        if (!SVGALogger.isLogEnabled()) return
        SVGALogger.getSVGALogger()?.error(tag, msg, null)
    }

    fun error(tag: String, error: Throwable) {
        if (!SVGALogger.isLogEnabled()) return
        SVGALogger.getSVGALogger()?.error(tag, error.message, error)
    }

    fun error(tag: String = TAG, msg: String, error: Throwable) {
        if (!SVGALogger.isLogEnabled()) return
        SVGALogger.getSVGALogger()?.error(tag, msg, error)
    }
}
