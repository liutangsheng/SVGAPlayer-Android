package com.opensource.svgaplayer.compose.audio

import android.media.AudioAttributes
import android.media.SoundPool
import com.opensource.svgaplayer.compose.model.SVGAComposition
import com.opensource.svgaplayer.compose.utils.log.LogUtils
import java.io.FileDescriptor
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

object SVGASoundManager {

    private val TAG = SVGASoundManager::class.java.simpleName

    @Volatile
    private var soundPool: SoundPool? = null

    private val soundCallBackMap = ConcurrentHashMap<Int, SVGASoundCallBack>()

    internal val audioExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SVGA-Compose-Audio").apply { isDaemon = true }
    }

    @Volatile
    private var volume: Float = 1f

    internal interface SVGASoundCallBack {
        fun onVolumeChange(value: Float)
        fun onComplete()
    }

    fun init(maxStreams: Int = 20) {
        LogUtils.debug(TAG, "init maxStreams=$maxStreams")
        if (soundPool != null) return
        synchronized(this) {
            if (soundPool != null) return
            val pool = getSoundPool(maxStreams)
            pool.setOnLoadCompleteListener { _, soundId, status ->
                LogUtils.debug(TAG, "SoundPool onLoadComplete soundId=$soundId status=$status")
                if (status != 0) {
                    LogUtils.error(TAG, "SoundPool failed to load soundId=$soundId status=$status")
                }
                soundCallBackMap[soundId]?.onComplete()
            }
            soundPool = pool
        }
    }

    fun release() {
        LogUtils.debug(TAG, "release")
        soundCallBackMap.clear()
    }

    fun setVolume(volume: Float, composition: SVGAComposition? = null) {
        if (!checkInit()) return
        if (volume !in 0f..1f) {
            LogUtils.error(TAG, "The volume level must be in the range 0f..1f")
            return
        }

        if (composition == null) {
            this.volume = volume
            val notified = Collections.newSetFromMap(IdentityHashMap<SVGASoundCallBack, Boolean>())
            for (callback in soundCallBackMap.values) {
                if (notified.add(callback)) {
                    callback.onVolumeChange(volume)
                }
            }
            return
        }

        composition.audioVolume = volume
        val pool = soundPool ?: return
        val audios = composition.audioList
        if (audios.isEmpty()) return

        audioExecutor.execute {
            for (audio in audios) {
                val streamId = audio.playID ?: continue
                pool.setVolume(streamId, volume, volume)
            }
        }
    }

    internal fun isInit(): Boolean = soundPool != null

    private fun checkInit(): Boolean {
        val initialized = isInit()
        if (!initialized) {
            LogUtils.error(TAG, "soundPool is null, call SVGASoundManager.init() first")
        }
        return initialized
    }

    private fun getSoundPool(maxStreams: Int): SoundPool {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
        return SoundPool.Builder()
            .setAudioAttributes(attributes)
            .setMaxStreams(maxStreams)
            .build()
    }

    internal fun load(
        callBack: SVGASoundCallBack?,
        fd: FileDescriptor?,
        offset: Long,
        length: Long,
        priority: Int,
    ): Int {
        if (!checkInit()) return -1
        val soundId = soundPool!!.load(fd, offset, length, priority)
        LogUtils.debug(TAG, "load soundId=$soundId")
        if ((callBack != null) && !soundCallBackMap.containsKey(soundId)) {
            soundCallBackMap[soundId] = callBack
        }
        return soundId
    }

    internal fun unload(soundId: Int) {
        if (!checkInit()) return
        LogUtils.debug(TAG, "unload soundId=$soundId")
        soundPool!!.unload(soundId)
        soundCallBackMap.remove(soundId)
    }

    internal fun play(soundId: Int, customVolume: Float? = null): Int {
        if (!checkInit()) return -1
        val playVolume = customVolume ?: volume
        return soundPool!!.play(soundId, playVolume, playVolume, 1, 0, 1.0f)
    }

    internal fun stop(streamId: Int) {
        if (!checkInit()) return
        soundPool!!.stop(streamId)
    }

    internal fun resume(streamId: Int) {
        if (!checkInit()) return
        soundPool!!.resume(streamId)
    }

    internal fun pause(streamId: Int) {
        if (!checkInit()) return
        soundPool!!.pause(streamId)
    }
}
