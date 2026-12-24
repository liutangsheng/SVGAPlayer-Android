package com.opensource.svgaplayer.compose.entities

import com.opensource.svgaplayer.compose.proto.AudioEntity
import java.util.concurrent.atomic.AtomicInteger

internal class SVGAAudioEntity(audioItem: AudioEntity) {
    val audioKey: String? = audioItem.audioKey
    val startFrame: Int = audioItem.startFrame ?: 0
    val endFrame: Int = audioItem.endFrame ?: 0
    val startTime: Int = audioItem.startTime ?: 0
    val totalTime: Int = audioItem.totalTime ?: 0
    var soundID: Int? = null

    @Volatile
    var playID: Int? = null
    val pendingPlayCount = AtomicInteger(0)
}
