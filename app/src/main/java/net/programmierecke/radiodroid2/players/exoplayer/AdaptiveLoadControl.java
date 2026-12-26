package net.programmierecke.radiodroid2.players.exoplayer;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

import net.programmierecke.radiodroid2.players.adaptive.AdaptiveBufferController;
import net.programmierecke.radiodroid2.players.adaptive.AdaptiveParams;

/**
 * 可在运行期调整缓冲阈值的 LoadControl。
 *
 * <p>直接继承 {@link DefaultLoadControl} 复用分配器与轨道缓冲额度管理，仅重写
 * 「何时继续加载」与「何时开始播放」两个判定，并每次从
 * {@link AdaptiveBufferController} 读取当前生效的阈值；因此蓄缓冲目标变化时无需重建播放器，
 * 不会丢失已缓冲数据或断开现有连接。</p>
 */
@OptIn(markerClass = UnstableApi.class)
public final class AdaptiveLoadControl extends DefaultLoadControl {

    private final AdaptiveBufferController controller;

    /** 当前是否在加载（与父子系统一致的滞回状态） */
    private boolean loading = true;
    private boolean notifiedLoading = true;

    public AdaptiveLoadControl(AdaptiveBufferController controller, AdaptiveParams params) {
        super(new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
                params.minBufferMs,
                params.minBufferMs,
                Math.max(params.maxBufferMs, params.minBufferMs),
                Math.max(params.maxBufferMs, params.minBufferMs),
                params.bufferForPlaybackMs,
                params.bufferForPlaybackMs,
                params.bufferForPlaybackAfterRebufferMs,
                params.bufferForPlaybackAfterRebufferMs,
                C.LENGTH_UNSET,
                true,
                true,
                0,
                false);
        this.controller = controller;
    }

    @Override
    public boolean shouldContinueLoading(LoadControl.Parameters parameters) {
        if (PlayerId.PRELOAD.equals(parameters.playerId)) {
            return super.shouldContinueLoading(parameters);
        }
        long maxBufferUs = (long) controller.getMaxBufferMs() * 1000L;
        long minBufferUs = (long) controller.getMinBufferMs() * 1000L;
        if (parameters.playbackSpeed > 1f) {
            minBufferUs = Math.min(
                    Util.getMediaDurationForPlayoutDuration(minBufferUs, parameters.playbackSpeed),
                    maxBufferUs);
        }
        minBufferUs = Math.max(minBufferUs, 500_000L);
        boolean continueLoading = loading;
        if (parameters.bufferedDurationUs < minBufferUs) {
            continueLoading = true;
        } else if (parameters.bufferedDurationUs >= maxBufferUs) {
            continueLoading = false;
        }
        loading = continueLoading;
        if (loading != notifiedLoading) {
            notifiedLoading = loading;
            controller.onLoadingActiveChanged(loading);
        }
        return loading;
    }

    @Override
    public boolean shouldStartPlayback(LoadControl.Parameters parameters) {
        long playoutDurationUs = Util.getPlayoutDurationForMediaDuration(
                parameters.bufferedDurationUs, parameters.playbackSpeed);
        long thresholdMs = parameters.rebuffering
                ? controller.getBufferForPlaybackAfterRebufferMs()
                : controller.getBufferForPlaybackMs();
        long thresholdUs = thresholdMs * 1000L;
        if (parameters.targetLiveOffsetUs != C.TIME_UNSET) {
            // 直播目标偏移限制：不为蓄缓冲而超过直播可接受延迟
            thresholdUs = Math.min(parameters.targetLiveOffsetUs / 2, thresholdUs);
        }
        return thresholdUs <= 0L || playoutDurationUs >= thresholdUs;
    }
}
