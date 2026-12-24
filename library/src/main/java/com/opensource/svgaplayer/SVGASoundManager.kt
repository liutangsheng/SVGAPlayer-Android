package com.opensource.svgaplayer

/**
 * @author Devin
 *
 * Created on 2/24/21.
 */
import android.media.AudioAttributes
import android.media.SoundPool
import com.opensource.svgaplayer.utils.log.LogUtils
import java.io.FileDescriptor
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Author : llk
 * Time : 2020/10/24
 * Description : svga 音频加载管理类
 * 将 SoundPool 抽取到单例里边，规避 load 资源之后不回调 onLoadComplete 的问题。
 *
 * 需要对 SVGASoundManager 进行初始化
 *
 * 相关文章：Android SoundPool 崩溃问题研究
 * https://zhuanlan.zhihu.com/p/29985198
 */
object SVGASoundManager {

    private val TAG = SVGASoundManager::class.java.simpleName

    @Volatile
    private var soundPool: SoundPool? = null

    private val soundCallBackMap: ConcurrentHashMap<Int, SVGASoundCallBack> = ConcurrentHashMap()

    internal val audioExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SVGA-Audio").apply { isDaemon = true }
    }

    /**
     * 音量设置，范围在 [0, 1] 之间
     */
    @Volatile
    private var volume: Float = 1f

    /**
     * 音频回调
     */
    internal interface SVGASoundCallBack {

        // 音量发生变化
        fun onVolumeChange(value: Float)

        // 音频加载完成
        fun onComplete()
    }

    fun init() {
        init(20)
    }

    fun init(maxStreams: Int) {
        LogUtils.debug(TAG, "**************** init **************** $maxStreams")
        if (soundPool != null) {
            return
        }
        soundPool = getSoundPool(maxStreams)
        soundPool?.setOnLoadCompleteListener { _, soundId, status ->
            LogUtils.debug(TAG, "SoundPool onLoadComplete soundId=$soundId status=$status")
            if (status == 0) { //加载该声音成功
                if (soundCallBackMap.containsKey(soundId)) {
                    soundCallBackMap[soundId]?.onComplete()
                }
            }
        }
    }

    fun release() {
        LogUtils.debug(TAG, "**************** release ****************")
        if (soundCallBackMap.isNotEmpty()) {
            soundCallBackMap.clear()
        }
    }

    /**
     * 根据当前播放实体，设置音量
     *
     * @param volume 范围在 [0, 1]
     * @param entity 根据需要控制对应 entity 音量大小，若为空则控制所有正在播放的音频音量
     */
    fun setVolume(volume: Float, entity: SVGAVideoEntity? = null) {
        if (!checkInit()) {
            return
        }

        if (volume !in 0f..1f) {
            LogUtils.error(TAG, "The volume level is in the range of 0 to 1 ")
            return
        }

        if (entity == null) {
            this.volume = volume
            val notified = Collections.newSetFromMap(IdentityHashMap<SVGASoundCallBack, Boolean>())
            for (callback in soundCallBackMap.values) {
                if (notified.add(callback)) {
                    callback.onVolumeChange(volume)
                }
            }
            return
        }

        entity.audioVolume = volume
        val pool = soundPool ?: return
        val audios = entity.audioList
        if (audios.isEmpty()) return

        audioExecutor.execute {
            for (audio in audios) {
                val streamId = audio.playID ?: continue
                pool.setVolume(streamId, volume, volume)
            }
        }
    }

    /**
     * 是否初始化
     * 如果没有初始化，就使用原来SvgaPlayer库的音频加载逻辑。
     * @return true 则已初始化， 否则为 false
     */
    internal fun isInit(): Boolean {
        return soundPool != null
    }

    private fun checkInit(): Boolean {
        val isInit = isInit()
        if (!isInit) {
            LogUtils.error(TAG, "soundPool is null, you need call init() !!!")
        }
        return isInit
    }

    private fun getSoundPool(maxStreams: Int): SoundPool {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
        return SoundPool.Builder().setAudioAttributes(attributes)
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

        LogUtils.debug(TAG, "load soundId=$soundId callBack=$callBack")

        if (callBack != null && !soundCallBackMap.containsKey(soundId)) {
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
        LogUtils.debug(TAG, "play soundId=$soundId")
        return soundPool!!.play(soundId, playVolume, playVolume, 1, 0, 1.0f)
    }

    internal fun stop(soundId: Int) {
        if (!checkInit()) return

        LogUtils.debug(TAG, "stop soundId=$soundId")
        soundPool!!.stop(soundId)
    }

    internal fun resume(soundId: Int) {
        if (!checkInit()) return

        LogUtils.debug(TAG, "resume soundId=$soundId")
        soundPool!!.resume(soundId)
    }

    internal fun pause(soundId: Int) {
        if (!checkInit()) return

        LogUtils.debug(TAG, "pause soundId=$soundId")
        soundPool!!.pause(soundId)
    }
}