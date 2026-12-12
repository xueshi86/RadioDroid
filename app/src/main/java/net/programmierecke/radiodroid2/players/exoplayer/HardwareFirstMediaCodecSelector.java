package net.programmierecke.radiodroid2.players.exoplayer;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 按轨道类型调整解码器候选顺序的选择器。
 *
 * <p>**音频、视频都优先硬件解码。** 硬件解码比软件解码省电、延迟低，是默认策略。
 *
 * <p>骁龙平台的 {@code c2.qti.aac.hw.decoder} 在部分 AAC 流上会卡死：喂入几帧后不再
 * 产出 PCM，播放器停在 BUFFERING，缓冲一路涨到上限也不出声。这类故障无法在“选解码器”
 * 时静态预判（同一条流在别的设备/别的版本正常），因此分两层处理：
 *
 * <ol>
 *     <li>**学习**：播放阶段由 {@code ExoPlayerWrapper} 的看门狗识别卡死，并把
 *         「本机该编码硬解不可用」记进 {@link DecoderCompatibilityStore}；</li>
 *     <li>**生效**：组装解码器时把这份记忆交给本选择器，命中的编码直接走软件候选，
 *         **不再先试硬件再回落**——否则每个同类电台都要白等数秒。</li>
 * </ol>
 *
 * <p>未命中记忆的编码照旧硬件优先；配合
 * {@code DefaultRenderersFactory.setEnableDecoderFallback(true)}，硬件初始化失败时
 * ExoPlayer 会在同一条流内立即切换到下一个候选，不会破坏播放。
 */
// 本类使用 Media3 标记 @UnstableApi 的底层 API（编解码器选择），
// 媒体3 官方对 unstable API 的语义在 patch 版本间相对稳定；以 @OptIn 显式声明依赖
@OptIn(markerClass = UnstableApi.class)
public class HardwareFirstMediaCodecSelector implements MediaCodecSelector {

    /** 排序权重：硬件 0 < 未知 1 < 纯软件 2，权重相同者保持默认顺序（稳定排序）。 */
    private static final Comparator<MediaCodecInfo> HARDWARE_FIRST =
            Comparator.comparingInt((MediaCodecInfo info) -> {
                if (info.hardwareAccelerated) {
                    return 0;
                }
                return info.softwareOnly ? 2 : 1;
            });

    /** 仅供解码器看门狗触发的会话级回退：纯软件 0 < 其余 1。 */
    private static final Comparator<MediaCodecInfo> SOFTWARE_FIRST =
            Comparator.comparingInt((MediaCodecInfo info) -> info.softwareOnly ? 0 : 1);

    private final boolean softwareAudioFallback;

    /** 本机已确认硬解不可用的音频编码（来自 {@link DecoderCompatibilityStore}） */
    @NonNull
    private final Set<String> softwareOnlyAudioMimeTypes;

    public HardwareFirstMediaCodecSelector() {
        this(false, null);
    }

    /**
     * @param softwareAudioFallback true 时音频候选一律改为软件优先；只在硬件解码被
     *                              {@code ExoPlayerWrapper} 的看门狗判定为卡死时由该会话使用
     * @param softwareOnlyAudioMimeTypes 本机已记住硬解不可用的音频编码，命中则直接软件优先
     */
    public HardwareFirstMediaCodecSelector(boolean softwareAudioFallback,
                                           @Nullable Set<String> softwareOnlyAudioMimeTypes) {
        this.softwareAudioFallback = softwareAudioFallback;
        this.softwareOnlyAudioMimeTypes = softwareOnlyAudioMimeTypes == null
                ? Collections.emptySet()
                : softwareOnlyAudioMimeTypes;
    }

    /** 音频走软件优先的会话级选择器（硬件解码卡死时的兜底） */
    public static HardwareFirstMediaCodecSelector softwareAudioFirst() {
        return new HardwareFirstMediaCodecSelector(true, null);
    }

    @Override
    public List<MediaCodecInfo> getDecoderInfos(String mimeType, boolean requiresSecureDecoder,
                                                boolean requiresTunnelingDecoder) throws MediaCodecUtil.DecoderQueryException {
        List<MediaCodecInfo> infos = MediaCodecSelector.DEFAULT
                .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
        boolean audioSoftwareFirst = mimeType.startsWith("audio/")
                && (softwareAudioFallback || softwareOnlyAudioMimeTypes.contains(mimeType));
        List<MediaCodecInfo> sorted = new ArrayList<>(infos);
        // 列表排序是稳定的：同权重保持 MediaCodec 列表原始顺序
        sorted.sort(audioSoftwareFirst ? SOFTWARE_FIRST : HARDWARE_FIRST);
        return sorted;
    }
}
