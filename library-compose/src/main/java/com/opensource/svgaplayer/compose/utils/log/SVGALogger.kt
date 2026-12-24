package com.opensource.svgaplayer.compose.utils.log

object SVGALogger {

    @Volatile
    private var logger: ILogger? = DefaultLogCat()

    @Volatile
    private var isLogEnabled = false

    fun injectSVGALoggerImp(logImp: ILogger): SVGALogger {
        logger = logImp
        return this
    }

    fun setLogEnabled(isEnabled: Boolean): SVGALogger {
        isLogEnabled = isEnabled
        return this
    }

    fun getSVGALogger(): ILogger? = logger

    fun isLogEnabled(): Boolean = isLogEnabled
}
