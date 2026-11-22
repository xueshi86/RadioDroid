package net.programmierecke.radiodroid2.players.exoplayer;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 硬件解码器优先的 MediaCodecSelector。
 *
 * <p>不改变 ExoPlayer 默认的能力过滤（不支持的 profile 依旧会被剔除），仅调整候选解码器的
 * 优先顺序：硬件解码器排前，软件解码器排后，其余（无法判定的）保持原有相对顺序。
 * 配合 {@code DefaultRenderersFactory.setEnableDecoderFallback(true)}，硬件解码器初始化失败时
 * ExoPlayer 会在同一条流内立即切换到下一个候选解码器，因此不会破坏播放。
 */
// 本类使用 Media3 标记 @UnstableApi 的底层 API（数据源/编解码器选择/事件线程等），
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

    @Override
    public List<MediaCodecInfo> getDecoderInfos(String mimeType, boolean requiresSecureDecoder,
                                                boolean requiresTunnelingDecoder) throws MediaCodecUtil.DecoderQueryException {
        List<MediaCodecInfo> infos = MediaCodecSelector.DEFAULT
                .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
        List<MediaCodecInfo> sorted = new ArrayList<>(infos);
        sorted.sort(HARDWARE_FIRST);
        return sorted;
    }
}