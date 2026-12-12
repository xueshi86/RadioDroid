package net.programmierecke.radiodroid2.players.exoplayer

import android.content.Context
import android.os.Handler
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import net.programmierecke.radiodroid2.players.loudness.LoudnessAudioProcessor

/**
 * 本项目的 RenderersFactory：固定音频渲染链的两个关键点。
 *
 * **1. 不挂系统的 `LoudnessCodecController`（Android 15+）**
 *
 * Media3 1.11 的 `AsynchronousMediaCodecAdapter.release()` 先调用系统的
 * `LoudnessCodecController.removeMediaCodec()`，之后才 `codec.release()`，两者之间没有
 * try-finally 保护。当解码器已不在 configured 状态（厂商解码器 flush 失败后进入
 * UNINITIALIZED，或被系统编解码器资源管理器回收）时，`removeMediaCodec()` 会抛
 * `IllegalArgumentException: Could not extract codec loudness information`，
 * 于是后面的 `codec.release()` **永远不执行**——每停止一次播放就泄漏一个硬件解码器实例。
 * 累积两三个之后新的硬件解码器申请直接 `NO_MEMORY`，系统资源管理器转而强行回收**正在播放**
 * 的那个解码器，听感上就是断续、跳音、失真甚至像快放。
 *
 * 因此这里用自带 `loudnessCodecController = null` 的构造器创建 `MediaCodecAudioRenderer`：
 * 响度交给本项目自己的 [LoudnessAudioProcessor]，不依赖系统接口。
 *
 * **2. 可选挂载本项目自己的响度处理器**（[loudnessEnabled] 为 true 时）
 *
 * 只替换处理器链，静音跳过与变速处理器由 `DefaultAudioProcessorChain` 照常补齐。
 *
 * @param stationUuid 本次播放的电台 UUID，用于把响度测量结果归属到电台
 * @param loudnessEnabled 是否启用逐台响度均衡
 */
@androidx.annotation.OptIn(UnstableApi::class)
class RadioRenderersFactory(
    context: Context,
    stationUuid: String?,
    private val loudnessEnabled: Boolean,
) : DefaultRenderersFactory(context) {

    /** 仅启用响度均衡时非空；暴露出来便于调试与状态查询。 */
    val loudnessProcessor: LoudnessAudioProcessor? =
        if (loudnessEnabled) {
            LoudnessAudioProcessor().apply { this.stationUuid = stationUuid }
        } else {
            null
        }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        // 不开启 float 输出与 AudioTrack 变速：本项目从不设置变速
        // （PlaybackParameters 仅被监听，从未修改），与历史行为保持一致。
        val builder = DefaultAudioSink.Builder(context)
        val processor = loudnessProcessor
        if (processor != null) {
            builder.setAudioProcessorChain(
                DefaultAudioSink.DefaultAudioProcessorChain(processor)
            )
        }
        return builder.build()
    }

    /**
     * 只构建 MediaCodec 音频渲染器，并显式关闭系统的 LoudnessCodecController（见类注释）。
     *
     * 本项目从不启用扩展渲染器（`EXTENSION_RENDERER_MODE_OFF`），因此这里不复制
     * `DefaultRenderersFactory` 中加载扩展渲染器（如 MidiRenderer）的分支。
     */
    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        out.add(
            MediaCodecAudioRenderer(
                context,
                getCodecAdapterFactory(),
                mediaCodecSelector,
                enableDecoderFallback,
                eventHandler,
                eventListener,
                audioSink,
                /* loudnessCodecController= */ null,
            )
        )
    }
}
