package com.opensource.svgaplayer.compose.model

import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.SoundPool
import com.opensource.svgaplayer.compose.audio.SVGASoundManager
import com.opensource.svgaplayer.compose.bitmap.SVGABitmapByteArrayDecoder
import com.opensource.svgaplayer.compose.bitmap.SVGABitmapFileDecoder
import com.opensource.svgaplayer.compose.cache.SVGACache
import com.opensource.svgaplayer.compose.entities.SVGAAudioEntity
import com.opensource.svgaplayer.compose.entities.SVGAPathEntity
import com.opensource.svgaplayer.compose.entities.SVGAVideoSpriteEntity
import com.opensource.svgaplayer.compose.proto.AudioEntity
import com.opensource.svgaplayer.compose.proto.MovieEntity
import com.opensource.svgaplayer.compose.proto.MovieParams
import com.opensource.svgaplayer.compose.utils.SVGARect
import com.opensource.svgaplayer.compose.utils.log.LogUtils
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

class SVGAComposition {

    companion object {
        private const val TAG = "SVGAComposition"
    }

    var antiAlias: Boolean = true
    var movieItem: MovieEntity? = null
        private set

    var videoSize: SVGARect = SVGARect(0.0, 0.0, 0.0, 0.0)
        private set

    var fps: Int = 15
        private set

    var frames: Int = 0
        private set

    internal var spriteList: List<SVGAVideoSpriteEntity> = emptyList()
    internal var hasMatteLayer: Boolean = false
        private set
    internal var audioList: List<SVGAAudioEntity> = emptyList()
    internal val audioGeneration = AtomicInteger(0)

    @Volatile
    internal var audioVolume: Float? = null
    internal var soundPool: SoundPool? = null
    private var soundCallback: SVGASoundManager.SVGASoundCallBack? = null
    internal var imageMap: HashMap<String, Bitmap> = HashMap()

    private var cacheDir: File = File("/")
    private var frameWidth: Int = 0
    private var frameHeight: Int = 0

    internal constructor(
        videoSize: SVGARect,
        fps: Int,
        frames: Int,
        spriteList: List<SVGAVideoSpriteEntity>,
        imageMap: HashMap<String, Bitmap> = HashMap(),
        audioList: List<SVGAAudioEntity> = emptyList(),
    ) {
        this.videoSize = videoSize
        this.fps = fps
        this.frames = frames
        this.spriteList = spriteList
        this.hasMatteLayer = spriteList.any { it.isMatte }
        this.imageMap = imageMap
        this.audioList = audioList
    }

    constructor(json: JSONObject, cacheDir: File, frameWidth: Int = 0, frameHeight: Int = 0) {
        this.frameWidth = frameWidth
        this.frameHeight = frameHeight
        this.cacheDir = cacheDir
        val movieJsonObject = json.optJSONObject("movie") ?: return
        setupByJson(movieJsonObject)
        try {
            parseImages(json)
        } catch (e: Exception) {
            LogUtils.error(TAG, e)
        } catch (e: OutOfMemoryError) {
            LogUtils.error(TAG, e)
        }
        resetSprites(json)
    }

    constructor(entity: MovieEntity, cacheDir: File, frameWidth: Int = 0, frameHeight: Int = 0) {
        this.frameWidth = frameWidth
        this.frameHeight = frameHeight
        this.cacheDir = cacheDir
        this.movieItem = entity
        entity.params?.let(::setupByMovie)
        try {
            parseImages(entity)
        } catch (e: Exception) {
            LogUtils.error(TAG, e)
        } catch (e: OutOfMemoryError) {
            LogUtils.error(TAG, e)
        }
        resetSprites(entity)
    }

    private fun setupByJson(movieObject: JSONObject) {
        movieObject.optJSONObject("viewBox")?.let { viewBoxObject ->
            val width = viewBoxObject.optDouble("width", 0.0)
            val height = viewBoxObject.optDouble("height", 0.0)
            videoSize = SVGARect(0.0, 0.0, width, height)
        }
        fps = movieObject.optInt("fps", 20)
        frames = movieObject.optInt("frames", 0)
    }

    private fun setupByMovie(movieParams: MovieParams) {
        val width = (movieParams.viewBoxWidth ?: 0.0f).toDouble()
        val height = (movieParams.viewBoxHeight ?: 0.0f).toDouble()
        videoSize = SVGARect(0.0, 0.0, width, height)
        fps = movieParams.fps ?: 20
        frames = movieParams.frames ?: 0
    }

    internal suspend fun prepareAudio() {
        val entity = movieItem ?: return
        if (entity.audios.isNullOrEmpty()) return
        val audiosFileMap = generateAudioFileMap(entity)
        if (audiosFileMap.isEmpty()) return

        suspendCancellableCoroutine<Unit> { continuation ->
            val resumed = AtomicBoolean(false)
            fun completeOnce() {
                if (resumed.compareAndSet(false, true) && continuation.isActive) {
                    continuation.resume(Unit)
                }
            }

            val expectedLoads = entity.audios.count { audio ->
                val totalTime = audio.totalTime ?: 0
                (totalTime != 0) && (audiosFileMap[audio.audioKey] != null)
            }
            if (expectedLoads == 0) {
                completeOnce()
                return@suspendCancellableCoroutine
            }

            val pendingLoads = AtomicInteger(expectedLoads)
            fun onOneDone() {
                if (pendingLoads.decrementAndGet() <= 0) {
                    completeOnce()
                }
            }

            setupSoundPool(entity) {
                onOneDone()
            }
            this.audioList = entity.audios.map { audio ->
                val item = createAudioEntity(audio, audiosFileMap)
                val totalTime = audio.totalTime ?: 0
                if ((totalTime != 0) && (audiosFileMap[audio.audioKey] != null)) {
                    val id = item.soundID
                    if ((id == null) || (id <= 0)) {
                        onOneDone()
                    }
                }
                item
            }
        }
    }

    private fun parseImages(json: JSONObject) {
        val imgJson = json.optJSONObject("images") ?: return
        imgJson.keys().forEach { imgKey ->
            val filePath = generateBitmapFilePath(imgJson[imgKey].toString(), imgKey)
            if (filePath.isEmpty()) return@forEach
            val bitmapKey = imgKey.replace(".matte", "")
            SVGABitmapFileDecoder.decodeBitmapFrom(filePath, frameWidth, frameHeight)?.let { bitmap ->
                imageMap[bitmapKey] = bitmap
            }
        }
    }

    private fun generateBitmapFilePath(imgName: String, imgKey: String): String {
        val path = "${cacheDir.absolutePath}/$imgName"
        val path1 = "$path.png"
        val path2 = "${cacheDir.absolutePath}/$imgKey.png"
        return when {
            File(path).exists() -> path
            File(path1).exists() -> path1
            File(path2).exists() -> path2
            else -> ""
        }
    }

    private fun parseImages(obj: MovieEntity) {
        obj.images?.entries?.forEach { (key, value) ->
            val byteArray = value.toByteArray()
            if (byteArray.size < 4) return@forEach
            if ((byteArray[0].toInt() == 73) && (byteArray[1].toInt() == 68) && (byteArray[2].toInt() == 51)) {
                return@forEach
            }
            val filePath = generateBitmapFilePath(value.utf8(), key)
            val bitmap = SVGABitmapByteArrayDecoder.decodeBitmapFrom(byteArray, frameWidth, frameHeight)
                ?: SVGABitmapFileDecoder.decodeBitmapFrom(filePath, frameWidth, frameHeight)
            if (bitmap != null) {
                imageMap[key] = bitmap
            }
        }
    }

    private fun resetSprites(json: JSONObject) {
        val mutableList = mutableListOf<SVGAVideoSpriteEntity>()
        val clipPathCache = HashMap<String, SVGAPathEntity>()
        json.optJSONArray("sprites")?.let { item ->
            for (i in 0 until item.length()) {
                item.optJSONObject(i)?.let { entryJson ->
                    mutableList.add(SVGAVideoSpriteEntity(entryJson, clipPathCache))
                }
            }
        }
        spriteList = mutableList.toList()
        hasMatteLayer = spriteList.any { it.isMatte }
    }

    private fun resetSprites(entity: MovieEntity) {
        val clipPathCache = HashMap<String, SVGAPathEntity>()
        spriteList = entity.sprites?.map { spriteEntity ->
            SVGAVideoSpriteEntity(spriteEntity, clipPathCache)
        } ?: listOf()
        hasMatteLayer = spriteList.any { it.isMatte }
    }

    private fun createAudioEntity(
        audio: AudioEntity,
        audiosFileMap: HashMap<String, File>,
    ): SVGAAudioEntity {
        val item = SVGAAudioEntity(audio)
        val startTime = (audio.startTime ?: 0).toDouble()
        val totalTime = (audio.totalTime ?: 0).toDouble()
        if (totalTime.toInt() == 0) return item
        audiosFileMap[audio.audioKey]?.let { file ->
            FileInputStream(file).use { fis ->
                val length = fis.available().toDouble()
                val offset = ((startTime / totalTime) * length).toLong()
                if (SVGASoundManager.isInit()) {
                    item.soundID = SVGASoundManager.load(
                        soundCallback,
                        fis.fd,
                        offset,
                        length.toLong(),
                        1,
                    )
                } else {
                    item.soundID = soundPool?.load(fis.fd, offset, length.toLong(), 1)
                }
            }
        }
        return item
    }

    private fun generateAudioFile(audioCache: File, value: ByteArray): File {
        audioCache.parentFile?.takeIf { !it.exists() }?.mkdirs()
        audioCache.createNewFile()
        FileOutputStream(audioCache).use { fos ->
            fos.write(value)
        }
        return audioCache
    }

    private fun generateAudioFileMap(entity: MovieEntity): HashMap<String, File> {
        val audiosDataMap = generateAudioMap(entity)
        val audiosFileMap = HashMap<String, File>()
        audiosDataMap.forEach { (key, value) ->
            val audioCache = SVGACache.buildAudioFile(key)
            audiosFileMap[key] = audioCache.takeIf { it.exists() } ?: generateAudioFile(audioCache, value)
        }
        return audiosFileMap
    }

    private fun generateAudioMap(entity: MovieEntity): HashMap<String, ByteArray> {
        val audiosDataMap = HashMap<String, ByteArray>()
        entity.images?.entries?.forEach { (imageKey, value) ->
            val byteArray = value.toByteArray()
            if (byteArray.size < 4) return@forEach
            val isId3 = (byteArray[0].toInt() == 73) && (byteArray[1].toInt() == 68) && (byteArray[2].toInt() == 51)
            val isMp3Frame = (byteArray[0].toInt() == -1) && (byteArray[1].toInt() == -5) && (byteArray[2].toInt() == -108)
            if (isId3 || isMp3Frame) {
                audiosDataMap[imageKey] = byteArray
            }
        }
        return audiosDataMap
    }

    private fun setupSoundPool(entity: MovieEntity, onClipLoaded: () -> Unit) {
        if (SVGASoundManager.isInit()) {
            soundCallback = object : SVGASoundManager.SVGASoundCallBack {
                override fun onVolumeChange(value: Float) {
                    SVGASoundManager.setVolume(value, this@SVGAComposition)
                }

                override fun onComplete() {
                    onClipLoaded()
                }
            }
            return
        }
        soundPool = generateSoundPool(entity)
        soundPool?.setOnLoadCompleteListener { _, _, _ ->
            onClipLoaded()
        }
    }

    private fun generateSoundPool(entity: MovieEntity): SoundPool? {
        return try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build()
            SoundPool.Builder()
                .setAudioAttributes(attributes)
                .setMaxStreams(maxOf(1, 12.coerceAtMost(entity.audios.size)))
                .build()
        } catch (e: Exception) {
            LogUtils.error(TAG, e)
            null
        }
    }

    fun resumeAudio() {
        val audios = audioList
        if (audios.isEmpty()) return
        val pool = soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (pool == null) && SVGASoundManager.isInit()
            for (audio in audios) {
                audio.playID?.let { playId ->
                    if (useSoundManager) {
                        SVGASoundManager.resume(playId)
                    } else {
                        pool?.resume(playId)
                    }
                }
            }
        }
    }

    fun pauseAudio() {
        val audios = audioList
        if (audios.isEmpty()) return
        val pool = soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (pool == null) && SVGASoundManager.isInit()
            for (audio in audios) {
                audio.playID?.let { playId ->
                    if (useSoundManager) {
                        SVGASoundManager.pause(playId)
                    } else {
                        pool?.pause(playId)
                    }
                }
            }
        }
    }

    fun stopAudio() {
        audioGeneration.incrementAndGet()
        val audios = audioList
        if (audios.isEmpty()) return
        val pool = soundPool
        SVGASoundManager.audioExecutor.execute {
            val useSoundManager = (pool == null) && SVGASoundManager.isInit()
            for (audio in audios) {
                audio.playID?.let { playId ->
                    if (useSoundManager) {
                        SVGASoundManager.stop(playId)
                    } else {
                        pool?.stop(playId)
                    }
                    audio.playID = null
                }
            }
        }
    }

    fun setAudioVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        audioVolume = clamped
        val audios = audioList
        if (audios.isEmpty()) return
        val pool = soundPool
        if ((pool == null) && SVGASoundManager.isInit()) {
            SVGASoundManager.setVolume(clamped, this)
            return
        }
        SVGASoundManager.audioExecutor.execute {
            for (audio in audios) {
                val streamId = audio.playID ?: continue
                pool?.setVolume(streamId, clamped, clamped)
            }
        }
    }

    fun clear() {
        audioGeneration.incrementAndGet()
        val audiosToClear = this.audioList
        val poolToRelease = this.soundPool
        audioVolume = null
        soundCallback = null
        soundPool = null
        audioList = emptyList()
        spriteList = emptyList()
        hasMatteLayer = false
        imageMap.clear()
        if (audiosToClear.isNotEmpty() || (poolToRelease != null)) {
            SVGASoundManager.audioExecutor.execute {
                val useSoundManager = (poolToRelease == null) && SVGASoundManager.isInit()
                for (audio in audiosToClear) {
                    audio.playID?.let { playId ->
                        if (useSoundManager) {
                            SVGASoundManager.stop(playId)
                        } else {
                            poolToRelease?.stop(playId)
                        }
                        audio.playID = null
                    }
                    if (useSoundManager) {
                        audio.soundID?.let { id -> SVGASoundManager.unload(id) }
                    }
                }
                poolToRelease?.release()
            }
        }
    }
}
