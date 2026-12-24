package com.opensource.svgaplayer.compose.cache

import android.content.Context
import com.opensource.svgaplayer.compose.parser.SVGAParser
import com.opensource.svgaplayer.compose.utils.log.LogUtils
import java.io.File
import java.net.URL
import java.security.MessageDigest

object SVGACache {
    enum class Type {
        DEFAULT,
        FILE,
    }

    private const val TAG = "SVGACache"

    @Volatile
    private var type: Type = Type.DEFAULT

    @Volatile
    private var cacheDir: String = "/"
        get() {
            val current = field
            if (current != "/") {
                val dir = File(current)
                if (!dir.exists()) {
                    dir.mkdirs()
                }
            }
            return current
        }

    fun onCreate(context: Context?, type: Type = Type.DEFAULT) {
        if (isInitialized()) return
        context ?: return
        cacheDir = "${context.applicationContext.cacheDir.absolutePath}/svga/"
        File(cacheDir).takeIf { !it.exists() }?.mkdirs()
        this.type = type
    }

    fun clearCache() {
        if (!isInitialized()) {
            LogUtils.error(TAG, "SVGACache is not init!")
            return
        }
        SVGAParser.threadPoolExecutor.execute {
            clearDir(cacheDir)
            LogUtils.info(TAG, "Clear svga cache done!")
        }
    }

    internal fun clearDir(path: String) {
        try {
            val dir = File(path)
            dir.takeIf { it.exists() }?.let { parentDir ->
                parentDir.listFiles()?.forEach { file ->
                    if (!file.exists()) return@forEach
                    if (file.isDirectory) {
                        clearDir(file.absolutePath)
                    }
                    file.delete()
                }
            }
        } catch (e: Exception) {
            LogUtils.error(TAG, "Clear svga cache path: $path fail", e)
        }
    }

    fun isInitialized(): Boolean = ("/" != cacheDir) && File(cacheDir).exists()

    fun isDefaultCache(): Boolean = type == Type.DEFAULT

    fun isCached(cacheKey: String): Boolean {
        return if (isDefaultCache()) {
            buildCacheDir(cacheKey)
        } else {
            buildSvgaFile(cacheKey)
        }.exists()
    }

    fun buildCacheKey(str: String): String {
        val messageDigest = MessageDigest.getInstance("MD5")
        messageDigest.update(str.toByteArray(Charsets.UTF_8))
        val digest = messageDigest.digest()
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun buildCacheKey(url: URL): String = buildCacheKey(url.toString())

    fun buildCacheDir(cacheKey: String): File = File("$cacheDir$cacheKey/")

    fun buildSvgaFile(cacheKey: String): File = File("$cacheDir$cacheKey.svga")

    fun buildAudioFile(audio: String): File = File("$cacheDir$audio.mp3")
}
