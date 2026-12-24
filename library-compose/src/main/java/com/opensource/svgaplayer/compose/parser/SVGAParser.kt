package com.opensource.svgaplayer.compose.parser

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.HttpResponseCache
import androidx.annotation.RawRes
import androidx.compose.ui.unit.IntSize
import com.opensource.svgaplayer.compose.cache.SVGACache
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.model.SVGACompositionSpec
import com.opensource.svgaplayer.compose.proto.MovieEntity
import com.opensource.svgaplayer.compose.utils.log.LogUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

private val fileLock = Any()

class SVGAParser(context: Context? = null) {

    private var appContext: Context? = context?.applicationContext

    open class FileDownloader {
        var noCache = false

        open suspend fun download(url: URL): ByteArray = withContext(Dispatchers.IO) {
            if ((HttpResponseCache.getInstalled() == null) && !noCache) {
                LogUtils.error(
                    TAG,
                    "SVGAParser cannot cache HTTP responses without HttpResponseCache installed.",
                )
            }
            val connection = (url.openConnection() as? HttpURLConnection)
                ?: throw IOException("Unsupported URL connection for $url")
            try {
                connection.connectTimeout = 20 * 1000
                connection.readTimeout = 20 * 1000
                connection.requestMethod = "GET"
                connection.setRequestProperty("Connection", "close")
                connection.connect()
                connection.inputStream.use { inputStream ->
                    readAsBytes(inputStream)
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    var fileDownloader: FileDownloader = FileDownloader()

    companion object {
        private const val TAG = "SVGAParser"
        private val threadNum = AtomicInteger(0)

        // appContext only ever stores applicationContext.
        @SuppressLint("StaticFieldLeak")
        private val sharedInstance = SVGAParser(null)

        internal var threadPoolExecutor: ThreadPoolExecutor =
            Executors.newCachedThreadPool { r ->
                Thread(r, "SVGAComposeParser-${threadNum.getAndIncrement()}").apply {
                    isDaemon = true
                }
            } as ThreadPoolExecutor

        fun setThreadPoolExecutor(executor: ThreadPoolExecutor) {
            threadPoolExecutor = executor
        }

        fun shareParser(): SVGAParser = sharedInstance

        private fun readAsBytes(inputStream: InputStream): ByteArray {
            ByteArrayOutputStream().use { out ->
                val buffer = ByteArray(4096)
                while (true) {
                    val count = inputStream.read(buffer, 0, buffer.size)
                    if (count <= 0) break
                    out.write(buffer, 0, count)
                }
                return out.toByteArray()
            }
        }
    }

    init {
        if (context != null) {
            SVGACache.onCreate(context)
        }
    }

    fun init(context: Context, cacheType: SVGACache.Type = SVGACache.Type.DEFAULT) {
        appContext = context.applicationContext
        SVGACache.onCreate(appContext, cacheType)
    }

    suspend fun decode(
        context: Context,
        spec: SVGACompositionSpec,
        frameSize: IntSize = IntSize.Zero,
        cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
    ): SVGAComposition {
        init(context, cacheType)
        return when (spec) {
            is SVGACompositionSpec.Asset -> decodeFromAssets(context, spec.assetName, frameSize, cacheType)
            is SVGACompositionSpec.Url -> decodeFromUrl(context, spec.url, frameSize, cacheType)
            is SVGACompositionSpec.File -> decodeFromFile(context, spec.file, frameSize, cacheType)
            is SVGACompositionSpec.RawRes -> decodeFromRawRes(context, spec.resId, frameSize, cacheType)
            is SVGACompositionSpec.Stream -> decodeFromInputStream(
                context = context,
                inputStream = spec.openStream(),
                cacheKey = spec.cacheKey,
                closeInputStream = spec.closeInputStream,
                frameSize = frameSize,
                cacheType = cacheType,
                alias = spec.cacheKey,
            )
        }
    }

    suspend fun decodeFromAssets(
        context: Context,
        name: String,
        frameSize: IntSize = IntSize.Zero,
        cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
    ): SVGAComposition = withContext(Dispatchers.IO) {
        init(context, cacheType)
        val cacheKey = SVGACache.buildCacheKey("file:///assets/$name")
        context.applicationContext.assets.open(name).use { stream ->
            decodeStreamInternal(stream, cacheKey, frameSize, cacheType, name)
        }
    }

    suspend fun decodeFromRawRes(
        context: Context,
        @RawRes resId: Int,
        frameSize: IntSize = IntSize.Zero,
        cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
    ): SVGAComposition = withContext(Dispatchers.IO) {
        init(context, cacheType)
        val cacheKey = SVGACache.buildCacheKey("android.resource://${context.packageName}/$resId")
        context.applicationContext.resources.openRawResource(resId).use { stream ->
            decodeStreamInternal(stream, cacheKey, frameSize, cacheType, "raw:$resId")
        }
    }

    suspend fun decodeFromFile(
        context: Context,
        file: File,
        frameSize: IntSize = IntSize.Zero,
        cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
    ): SVGAComposition = withContext(Dispatchers.IO) {
        init(context, cacheType)
        val cacheKey = SVGACache.buildCacheKey("file://${file.absolutePath}:${file.lastModified()}:${file.length()}")
        FileInputStream(file).use { stream ->
            decodeStreamInternal(stream, cacheKey, frameSize, cacheType, file.name)
        }
    }

    suspend fun decodeFromUrl(
        context: Context,
        urlString: String,
        frameSize: IntSize = IntSize.Zero,
        cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
    ): SVGAComposition = withContext(Dispatchers.IO) {
        init(context, cacheType)
        val url = URL(urlString)
        val cacheKey = SVGACache.buildCacheKey(url)
        val dirCache = SVGACache.buildCacheDir(cacheKey)
        val fileCache = SVGACache.buildSvgaFile(cacheKey)
        if ((cacheType == SVGACache.Type.DEFAULT) && dirCache.exists()) {
            decodeFromCacheDir(cacheKey, frameSize)
        } else if ((cacheType == SVGACache.Type.FILE) && fileCache.exists()) {
            decodeFromCachedSvgaFile(cacheKey, frameSize)
        } else {
            val bytes = fileDownloader.download(url)
            decodeBytesInternal(bytes, cacheKey, frameSize, cacheType, urlString)
        }
    }

    suspend fun decodeFromInputStream(
        context: Context,
        inputStream: InputStream,
        cacheKey: String,
        closeInputStream: Boolean = true,
        frameSize: IntSize = IntSize.Zero,
        cacheType: SVGACache.Type = SVGACache.Type.DEFAULT,
        alias: String? = null,
    ): SVGAComposition = withContext(Dispatchers.IO) {
        init(context, cacheType)
        try {
            decodeStreamInternal(inputStream, cacheKey, frameSize, cacheType, alias ?: cacheKey)
        } finally {
            if (closeInputStream) {
                inputStream.close()
            }
        }
    }

    private suspend fun decodeStreamInternal(
        inputStream: InputStream,
        cacheKey: String,
        frameSize: IntSize,
        cacheType: SVGACache.Type,
        alias: String,
    ): SVGAComposition {
        val bytes = readAsBytes(inputStream)
        return decodeBytesInternal(bytes, cacheKey, frameSize, cacheType, alias)
    }

    private suspend fun decodeBytesInternal(
        bytes: ByteArray,
        cacheKey: String,
        frameSize: IntSize,
        cacheType: SVGACache.Type,
        alias: String,
    ): SVGAComposition {
        if (isZipFile(bytes)) {
            synchronized(fileLock) {
                val cacheDir = SVGACache.buildCacheDir(cacheKey)
                if (!cacheDir.exists()) {
                    ByteArrayInputStream(bytes).use { bais ->
                        unzip(bais, cacheKey)
                    }
                }
            }
            return decodeFromCacheDir(cacheKey, frameSize)
        }

        if (cacheType == SVGACache.Type.FILE) {
            writeSvgaCacheFile(cacheKey, bytes)
        }
        LogUtils.info(TAG, "inflate start for $alias")
        val inflated = inflate(bytes)
        val movieEntity = MovieEntity.ADAPTER.decode(inflated)
        val composition = SVGAComposition(movieEntity, File(cacheKey), frameSize.width, frameSize.height)
        composition.prepareAudio()
        return composition
    }

    private suspend fun decodeFromCachedSvgaFile(
        cacheKey: String,
        frameSize: IntSize,
    ): SVGAComposition {
        val file = SVGACache.buildSvgaFile(cacheKey)
        val bytes = FileInputStream(file).use { readAsBytes(it) }
        return if (isZipFile(bytes)) {
            synchronized(fileLock) {
                if (!SVGACache.buildCacheDir(cacheKey).exists()) {
                    ByteArrayInputStream(bytes).use { bais -> unzip(bais, cacheKey) }
                }
            }
            decodeFromCacheDir(cacheKey, frameSize)
        } else {
            val inflated = inflate(bytes)
            val composition = SVGAComposition(
                MovieEntity.ADAPTER.decode(inflated),
                File(cacheKey),
                frameSize.width,
                frameSize.height,
            )
            composition.prepareAudio()
            composition
        }
    }

    private suspend fun decodeFromCacheDir(
        cacheKey: String,
        frameSize: IntSize,
    ): SVGAComposition {
        val cacheDir = SVGACache.buildCacheDir(cacheKey)
        val binaryFile = File(cacheDir, "movie.binary")
        if (binaryFile.isFile) {
            return try {
                FileInputStream(binaryFile).use { fis ->
                    val composition = SVGAComposition(
                        MovieEntity.ADAPTER.decode(fis),
                        cacheDir,
                        frameSize.width,
                        frameSize.height,
                    )
                    composition.prepareAudio()
                    composition
                }
            } catch (e: Exception) {
                binaryFile.delete()
                cacheDir.delete()
                throw e
            }
        }
        val specFile = File(cacheDir, "movie.spec")
        if (specFile.isFile) {
            return try {
                val jsonBytes = FileInputStream(specFile).use { readAsBytes(it) }
                SVGAComposition(
                    JSONObject(String(jsonBytes, Charsets.UTF_8)),
                    cacheDir,
                    frameSize.width,
                    frameSize.height,
                )
            } catch (e: Exception) {
                specFile.delete()
                cacheDir.delete()
                throw e
            }
        }
        throw IOException("Missing movie.binary or movie.spec in $cacheDir")
    }

    private fun writeSvgaCacheFile(cacheKey: String, bytes: ByteArray) {
        val cacheFile = SVGACache.buildSvgaFile(cacheKey)
        try {
            cacheFile.parentFile?.takeIf { !it.exists() }?.mkdirs()
            if (!cacheFile.exists()) {
                cacheFile.createNewFile()
                FileOutputStream(cacheFile).use { fos ->
                    fos.write(bytes)
                }
            }
        } catch (e: Exception) {
            LogUtils.error(TAG, "create cache file fail", e)
            cacheFile.delete()
        }
    }

    private fun inflate(byteArray: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(byteArray, 0, byteArray.size)
            val buffer = ByteArray(4096)
            ByteArrayOutputStream().use { out ->
                while (true) {
                    val count = inflater.inflate(buffer, 0, buffer.size)
                    if (count <= 0) break
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
        } finally {
            inflater.end()
        }
    }

    private fun isZipFile(bytes: ByteArray): Boolean {
        return (bytes.size > 4) &&
            (bytes[0].toInt() == 80) &&
            (bytes[1].toInt() == 75) &&
            (bytes[2].toInt() == 3) &&
            (bytes[3].toInt() == 4)
    }

    private fun unzip(inputStream: InputStream, cacheKey: String) {
        val cacheDir = SVGACache.buildCacheDir(cacheKey)
        cacheDir.mkdirs()
        try {
            BufferedInputStream(inputStream).use { bis ->
                ZipInputStream(bis).use { zis ->
                    val buff = ByteArray(4096)
                    while (true) {
                        val zipItem = zis.nextEntry ?: break
                        val name = zipItem.name
                        if (name.contains("../") || name.contains("/")) {
                            continue
                        }
                        val file = File(cacheDir, name)
                        ensureUnzipSafety(file, cacheDir.absolutePath)
                        FileOutputStream(file).use { fos ->
                            while (true) {
                                val readBytes = zis.read(buff)
                                if (readBytes <= 0) break
                                fos.write(buff, 0, readBytes)
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }
        } catch (e: Exception) {
            SVGACache.clearDir(cacheDir.absolutePath)
            cacheDir.delete()
            throw e
        }
    }

    private fun ensureUnzipSafety(outputFile: File, dstDirPath: String) {
        val dstDirCanonicalPath = File(dstDirPath).canonicalPath
        val outputFileCanonicalPath = outputFile.canonicalPath
        if ((outputFileCanonicalPath != dstDirCanonicalPath) &&
            !outputFileCanonicalPath.startsWith(dstDirCanonicalPath + File.separator)
        ) {
            throw IOException("Found Zip Path Traversal Vulnerability with $dstDirCanonicalPath")
        }
    }
}
