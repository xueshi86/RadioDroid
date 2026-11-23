package net.programmierecke.radiodroid2.players.loudness

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * 在音频链中挂上 [LoudnessAudioProcessor] 的 RenderersFactory。
 *
 * 只替换处理器链，不改动解码器选择（硬解优先由外层继续通过
 * `setMediaCodecSelector` 配置）。处理器链默认包含的静音跳过与变速处理
 * 在电台播放场景下用不到，故直接以测量处理器单独组成链。
 *
 * @param stationUuid 本次播放的电台 UUID，用于把测量结果归属到电台
 */
@androidx.annotation.OptIn(UnstableApi::class)
class LoudnessRenderersFactory(
    context: Context,
    stationUuid: String?,
) : DefaultRenderersFactory(context) {

    /** 暴露给播放包装层，便于调试与状态查询。 */
    val processor: LoudnessAudioProcessor = LoudnessAudioProcessor().apply {
        this.stationUuid = stationUuid
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        // 不调用 setEnableAudioTrackPlaybackParams：该接口在 Media3 1.11 已废弃，
        // 且本项目从不设置变速（PlaybackParameters 仅被监听，从未修改），无需该能力。
        return DefaultAudioSink.Builder(context)
            .setAudioProcessorChain(
                DefaultAudioSink.DefaultAudioProcessorChain(processor)
            )
            .setEnableFloatOutput(enableFloatOutput)
            .build()
    }
}
